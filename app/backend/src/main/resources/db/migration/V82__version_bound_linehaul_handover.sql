-- Accepted actual-reroute: version-bound two-sided origin Handover.
-- Same Runtime entrypoints, one shared Handover core; immutable old facts and closed defaults.
DO $$ DECLARE owner_name NAME;BEGIN
 SELECT pg_get_userbyid(nspowner) INTO owner_name FROM pg_namespace WHERE nspname='dispatch';
 IF NOT EXISTS(SELECT 1 FROM pg_roles WHERE rolname=owner_name AND NOT rolcanlogin AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
 OR pg_has_role('${runtimeRole}',owner_name,'MEMBER') THEN RAISE EXCEPTION 'LINEHAUL_NOLOGIN_OWNER_REQUIRED' USING ERRCODE='42501';END IF;
END $$;
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch'));END $$;

-- One immutable capture per current Trip revision. Historical assignment/session
-- rows are preserved; a route revision invalidates prior progress, not its history.
DO $$ DECLARE binding RECORD;old_key NAME;matches INTEGER;keys SMALLINT[];BEGIN
 FOR binding IN SELECT * FROM(VALUES
  ('linehaul_handover_scan',ARRAY['assignment_id','actor_id','session_id','kind','scan_value']::TEXT[],'linehaul_scan_trip_revision_identity'),
  ('linehaul_handover_confirmation',ARRAY['assignment_id','actor_id','session_id','side']::TEXT[],'linehaul_confirmation_trip_revision_identity'))x(table_name,columns,new_name)
 LOOP
  SELECT array_agg(a.attnum ORDER BY u.n) INTO keys FROM unnest(binding.columns)WITH ORDINALITY u(name,n)JOIN pg_attribute a ON a.attrelid=('dispatch.'||binding.table_name)::regclass AND a.attname=u.name;
  SELECT count(*),min(conname::TEXT) INTO matches,old_key FROM pg_constraint WHERE conrelid=('dispatch.'||binding.table_name)::regclass AND contype='u' AND conkey=keys;
  IF matches<>1 THEN RAISE EXCEPTION 'HANDOVER_REVISION_UNIQUE_REQUIRED';END IF;
  EXECUTE format('ALTER TABLE dispatch.%I DROP CONSTRAINT %I',binding.table_name,old_key);
  EXECUTE format('ALTER TABLE dispatch.%I ADD CONSTRAINT %I UNIQUE(%s,trip_version)',binding.table_name,binding.new_name,array_to_string(binding.columns,','));
 END LOOP;
END $$;

CREATE FUNCTION dispatch.linehaul_handover_route_matches(p_trip UUID,p_version BIGINT,p_reference JSONB) RETURNS VOID LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE actual JSONB;BEGIN
 IF jsonb_typeof(p_reference) IS DISTINCT FROM 'object'
 OR(SELECT array_agg(k ORDER BY k)FROM jsonb_object_keys(p_reference)k)IS DISTINCT FROM ARRAY['routeRevisionId','routeVersion']::TEXT[]
 OR jsonb_typeof(p_reference->'routeVersion') IS DISTINCT FROM 'number' OR p_reference->>'routeVersion' !~ '^(0|[1-9][0-9]{0,15})$'
 OR(p_reference->>'routeVersion')::BIGINT NOT BETWEEN 0 AND 9007199254740991
 OR((p_reference->>'routeVersion')::BIGINT=0 AND p_reference->'routeRevisionId' IS DISTINCT FROM 'null'::JSONB)
 OR((p_reference->>'routeVersion')::BIGINT>0 AND(jsonb_typeof(p_reference->'routeRevisionId')IS DISTINCT FROM 'string'
  OR p_reference->>'routeRevisionId' !~ '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'
  OR p_reference->>'routeRevisionId'='00000000-0000-0000-0000-000000000000'))
 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 actual:=dispatch.linehaul_reroute_effective_json(p_trip,p_version);
 IF p_reference IS DISTINCT FROM jsonb_build_object('routeVersion',actual->'routeVersion','routeRevisionId',actual->'routeRevisionId')
 THEN RAISE EXCEPTION 'PRECONDITION_STALE' USING ERRCODE='23514';END IF;
END $$;
CREATE FUNCTION dispatch.linehaul_handover_only_reroutes_between(p_trip UUID,p_after BIGINT,p_through BIGINT,p_assignment UUID) RETURNS BOOLEAN LANGUAGE sql SET search_path=pg_catalog AS $$
 SELECT p_through>=p_after AND(SELECT count(*)FROM dispatch.linehaul_trip_revision r WHERE r.trip_id=p_trip AND r.version>p_after AND r.version<=p_through)=p_through-p_after
 AND NOT EXISTS(SELECT 1 FROM dispatch.linehaul_trip_revision r LEFT JOIN dispatch.linehaul_reroute_revision rr ON rr.id=r.reroute_revision_id AND rr.trip_id=r.trip_id AND rr.trip_version=r.version AND rr.assignment_id=r.assignment_id
 WHERE r.trip_id=p_trip AND r.version>p_after AND r.version<=p_through AND(rr.id IS NULL OR r.assignment_id<>p_assignment))
$$;
CREATE FUNCTION dispatch.linehaul_handover_effective_destination(p_trip UUID) RETURNS UUID LANGUAGE sql SET search_path=pg_catalog AS $$
 SELECT(dispatch.linehaul_reroute_effective_json(t.id,t.version)->'effectiveLeg'->>'destinationSiteId')::UUID FROM dispatch.linehaul_trip t WHERE t.id=p_trip
$$;
CREATE FUNCTION dispatch.linehaul_handover_effective_route_current(p_trip UUID,p_environment TEXT) RETURNS VOID LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;leg JSONB;BEGIN
 SELECT * INTO t FROM dispatch.linehaul_trip WHERE id=p_trip;leg:=dispatch.linehaul_reroute_effective_json(t.id,t.version)->'effectiveLeg';
 IF NOT dispatch.station_manifest_same_route(leg,dispatch.station_manifest_route(t.origin_site_id,p_environment,dispatch.station_manifest_reference(leg)))
 THEN RAISE EXCEPTION 'ROUTE_STALE' USING ERRCODE='23514';END IF;
END $$;


CREATE FUNCTION dispatch.linehaul_handover_courier_allowed_versioned(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_trip UUID,p_write BOOLEAN,p_routed BOOLEAN)
RETURNS BOOLEAN LANGUAGE sql SET search_path=pg_catalog AS $$
 SELECT coalesce(identity.linehaul_courier_session_bound(p_actor,p_session,p_auth,p_environment)
 AND EXISTS(SELECT 1 FROM dispatch.linehaul_trip t JOIN dispatch.linehaul_trip_assignment a ON a.id=t.assignment_id WHERE t.id=p_trip AND a.driver_id=p_actor
 AND dispatch.linehaul_driver(p_actor,p_environment,t.origin_site_id,CASE WHEN p_routed THEN dispatch.linehaul_handover_effective_destination(t.id)ELSE t.destination_site_id END)IS NOT NULL
 AND(NOT p_write OR NOT EXISTS(SELECT 1 FROM unnest(CASE WHEN p_routed THEN ARRAY[t.origin_site_id,dispatch.linehaul_handover_effective_destination(t.id)]ELSE ARRAY[t.origin_site_id]END)x(site)
 WHERE NOT EXISTS(SELECT 1 FROM dispatch.operational_site_assignment g WHERE g.account_id=p_actor AND g.site_id=x.site AND g.permission='LINEHAUL_HANDOVER'AND g.state='ACTIVE'AND g.effective_from<=clock_timestamp()AND g.effective_to>clock_timestamp())))),FALSE)
$$;

CREATE FUNCTION dispatch.linehaul_handover_trip_versioned(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_side TEXT,p_site UUID,p_trip UUID,p_write BOOLEAN,p_routed BOOLEAN)
RETURNS dispatch.linehaul_trip LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;BEGIN
 SELECT * INTO t FROM dispatch.linehaul_trip WHERE id=p_trip AND(p_side='COURIER' OR origin_site_id=p_site);
 IF t.id IS NULL OR(p_side='COURIER' AND NOT EXISTS(SELECT 1 FROM dispatch.linehaul_trip_assignment a WHERE a.id=t.assignment_id AND a.driver_id=p_actor))
 THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 IF p_side='COURIER' AND NOT dispatch.linehaul_handover_courier_allowed_versioned(p_actor,p_session,p_auth,p_environment,t.id,p_write,p_routed)
 THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 IF NOT p_routed THEN PERFORM dispatch.linehaul_reroute_legacy_guard(p_actor,p_site,jsonb_build_object('tripId',t.id),FALSE);END IF;
 IF p_routed THEN PERFORM dispatch.linehaul_reroute_effective_json(t.id,t.version);END IF;
 RETURN t;
END $$;

CREATE FUNCTION dispatch.linehaul_handover_validate_versioned(p_operation TEXT,p_command JSONB,p_side TEXT,p_routed BOOLEAN) RETURNS VOID LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE scan JSONB;checklist JSONB;value TEXT;BEGIN
 IF p_operation IS NULL OR p_operation NOT IN('SCAN','CONFIRM') OR jsonb_typeof(p_command) IS DISTINCT FROM 'object'
  OR(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_command) k) IS DISTINCT FROM (CASE WHEN p_routed THEN ARRAY['checklist','expectedVersion','routing','scan','tripId']ELSE ARRAY['checklist','expectedVersion','scan','tripId']END)::TEXT[]
  OR (p_command->>'tripId')::UUID IS NULL OR (p_command->>'tripId')::UUID='00000000-0000-0000-0000-000000000000'
  OR (p_command->>'expectedVersion')::BIGINT IS NULL OR (p_command->>'expectedVersion')::BIGINT NOT BETWEEN 1 AND 9007199254740990
 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 scan:=p_command->'scan';checklist:=p_command->'checklist';
 IF p_operation='SCAN' THEN
  IF checklist IS DISTINCT FROM 'null'::JSONB OR jsonb_typeof(scan) IS DISTINCT FROM 'object'
   OR(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(scan) k) IS DISTINCT FROM ARRAY['kind','value']::TEXT[]
   OR scan->>'kind' IS NULL OR scan->>'kind' NOT IN('SEAL','PARCEL') OR jsonb_typeof(scan->'value') IS DISTINCT FROM 'string'
  THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  value:=scan->>'value';
  IF(scan->>'kind'='SEAL' AND(value !~ '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$' OR value='00000000-0000-0000-0000-000000000000'))
   OR(scan->>'kind'='PARCEL' AND value !~ '^AP-P-[0-9a-f]{32}$') THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 ELSIF scan IS DISTINCT FROM 'null'::JSONB OR(p_side='OPS' AND checklist IS DISTINCT FROM 'null'::JSONB)
  OR(p_side='COURIER' AND(jsonb_typeof(checklist) IS DISTINCT FROM 'object'
   OR(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(checklist) k) IS DISTINCT FROM ARRAY['loadChecked','vehicleChecked']::TEXT[]
   OR checklist->'loadChecked' IS DISTINCT FROM 'true'::JSONB OR checklist->'vehicleChecked' IS DISTINCT FROM 'true'::JSONB))
 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
END $$;

CREATE FUNCTION dispatch.linehaul_handover_origin_source_versioned(p_trip UUID,p_environment TEXT,p_routed BOOLEAN)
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
  OR h.environment<>p_environment OR (CASE WHEN p_routed THEN NOT dispatch.linehaul_handover_only_reroutes_between(t.id,a.version,h.trip_version-1,a.id)ELSE h.trip_version<>a.version+1 END) OR h.trip_version>t.version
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

CREATE FUNCTION dispatch.linehaul_handover_current_source_versioned(p_trip UUID,p_environment TEXT,p_routed BOOLEAN) RETURNS VOID LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;m dispatch.station_manifest;BEGIN
 SELECT * INTO t FROM dispatch.linehaul_trip WHERE id=p_trip;
 IF p_routed THEN
  IF t.state='ASSIGNED' THEN PERFORM dispatch.linehaul_source(t.origin_site_id,t.manifest_id,t.manifest_version,t.seal_id,p_environment,FALSE);
  ELSE
   IF t.state<>'HANDOVER_CONFIRMED' THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
   PERFORM dispatch.linehaul_handover_origin_source_versioned(t.id,p_environment,TRUE);
   IF dispatch.linehaul_transport_held(t.id)IS DISTINCT FROM ARRAY(SELECT i.parcel_id FROM dispatch.station_manifest held_manifest JOIN dispatch.station_manifest_item i ON i.revision_id=held_manifest.revision_id WHERE held_manifest.id=t.manifest_id ORDER BY i.parcel_id)
   THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
  END IF;RETURN;
 END IF;
 IF t.state='ASSIGNED' THEN
  PERFORM dispatch.linehaul_source(t.origin_site_id,t.manifest_id,t.manifest_version,t.seal_id,p_environment,FALSE);
 ELSE
  SELECT * INTO m FROM dispatch.station_manifest WHERE id=t.manifest_id;
  IF NOT EXISTS(SELECT 1 FROM dispatch.custody_movement cm WHERE cm.trip_id=t.id AND cm.trip_version=t.version AND cm.environment=p_environment)
   OR EXISTS(SELECT 1 FROM dispatch.station_manifest_item i JOIN dispatch.linehaul_trip_assignment a ON a.id=t.assignment_id
    LEFT JOIN dispatch.pilot_custody c ON c.parcel_id=i.parcel_id AND c.shipment_id=i.shipment_id
    LEFT JOIN dispatch.custody_movement cm ON cm.id=c.current_movement_id AND cm.trip_id=t.id
    WHERE i.revision_id=m.revision_id AND(c.parcel_id IS NULL OR cm.id IS NULL OR c.current_holder_kind<>'COURIER' OR c.current_courier_id<>a.driver_id))
   THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 END IF;
END $$;

CREATE FUNCTION dispatch.linehaul_handover_workspace_versioned(p_trip UUID,p_version BIGINT,p_actor UUID,p_session UUID,p_auth BIGINT,p_side TEXT,p_environment TEXT,p_routed BOOLEAN)
RETURNS JSONB LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;r dispatch.linehaul_trip_revision;j JSONB;scans JSONB;seal BOOLEAN;confirmed BOOLEAN;completed JSONB;can_write BOOLEAN;BEGIN
 SELECT * INTO t FROM dispatch.linehaul_trip WHERE id=p_trip;
 SELECT * INTO r FROM dispatch.linehaul_trip_revision WHERE trip_id=t.id AND version=p_version;
 j:=dispatch.linehaul_trip_json(p_trip,p_version);
 SELECT coalesce(jsonb_agg(x.parcel_id ORDER BY x.parcel_id) FILTER(WHERE x.kind='PARCEL'),'[]'::JSONB),coalesce(bool_or(x.kind='SEAL'),FALSE)
  INTO scans,seal FROM dispatch.linehaul_handover_scan x WHERE x.trip_id=t.id AND x.assignment_id=r.assignment_id
   AND x.actor_id=p_actor AND x.session_id=p_session AND x.security_version=p_auth AND x.side=p_side
   AND(NOT p_routed OR x.trip_version=coalesce((SELECT cm.trip_version-1 FROM dispatch.custody_movement cm WHERE cm.trip_id=t.id AND cm.movement_kind='OUTBOUND_HANDOVER'AND cm.trip_version<=p_version),p_version));
 SELECT jsonb_build_object('movementId',cm.id,'tripVersion',cm.trip_version,'confirmedAt',cm.occurred_at)
  INTO completed FROM dispatch.custody_movement cm WHERE cm.trip_id=t.id AND cm.movement_kind='OUTBOUND_HANDOVER' AND cm.trip_version<=p_version;
 confirmed:=completed IS NOT NULL OR EXISTS(SELECT 1 FROM dispatch.linehaul_handover_confirmation c
  WHERE c.trip_id=t.id AND c.assignment_id=r.assignment_id AND c.side='COURIER' AND(NOT p_routed OR c.trip_version=p_version)
   AND dispatch.linehaul_handover_courier_allowed_versioned(c.actor_id,c.session_id,c.security_version,p_environment,t.id,TRUE,p_routed));
 can_write:=completed IS NULL AND(CASE WHEN p_side='OPS' THEN dispatch.linehaul_ops_allowed(p_actor,t.origin_site_id,p_environment,'TRANSFER_HANDOVER')
  ELSE dispatch.linehaul_handover_courier_allowed_versioned(p_actor,p_session,p_auth,p_environment,t.id,TRUE,p_routed) END);
 RETURN jsonb_build_object('trip',j,'scans',jsonb_build_object('sealVerified',seal,'parcelIds',scans),'driverConfirmed',confirmed,'handover',completed,'canHandover',can_write)||(CASE WHEN p_routed THEN jsonb_build_object('schemaVersion','LINEHAUL_HANDOVER_ROUTING_2','effectiveRoute',dispatch.linehaul_reroute_effective_json(t.id,p_version))ELSE '{}'::JSONB END);
END $$;

CREATE FUNCTION dispatch.linehaul_handover_read_versioned(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_side TEXT,p_site UUID,p_operation TEXT,p_input JSONB,p_routed BOOLEAN)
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
  IF p_operation='REPLAY' THEN command:=p_input->'command';op:=p_input->>'operation';PERFORM dispatch.linehaul_handover_validate_versioned(op,command,p_side,p_routed);
   t:=dispatch.linehaul_handover_trip_versioned(p_actor,p_session,p_auth,p_environment,p_side,p_site,(command->>'tripId')::UUID,TRUE,p_routed);
  END IF;
  SELECT x.* INTO receipt FROM dispatch.station_command_receipt x WHERE x.actor_id=p_actor AND x.operation_key=key
   AND(p_side='COURIER' AND x.operation IN('HANDOVER_COURIER_SCAN','HANDOVER_COURIER_CONFIRM') OR p_side='OPS' AND x.site_id=p_site AND x.operation IN('HANDOVER_OPS_SCAN','HANDOVER_OPS_CONFIRM'));
  IF receipt.operation_key IS NOT NULL THEN
   t:=dispatch.linehaul_handover_trip_versioned(p_actor,p_session,p_auth,p_environment,p_side,p_site,receipt.target_id,TRUE,p_routed);
   IF p_operation='REPLAY' THEN
    h:=sha256(convert_to(jsonb_build_array(CASE WHEN p_routed THEN 'LINEHAUL_HANDOVER_ROUTING_2'ELSE 'LINEHAUL_HANDOVER_V1'END,p_side,p_actor,t.origin_site_id,op,command)::TEXT,'UTF8'));
    IF receipt.operation<>'HANDOVER_'||p_side||'_'||op OR receipt.input_digest<>h THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514';END IF;
    RETURN jsonb_build_object('result',jsonb_set(receipt.result,'{receipt,replayed}','true'::JSONB),'route',NULL);
   END IF;
   RETURN jsonb_set(receipt.result,'{receipt,replayed}','true'::JSONB);
  END IF;
  IF p_operation='COMMAND' THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
  RETURN jsonb_build_object('result',NULL,'route',CASE WHEN p_routed THEN dispatch.linehaul_reroute_effective_json(t.id,t.version)->'effectiveLeg'ELSE(dispatch.linehaul_handover_manifest(t.id))->'route'END);
 ELSIF p_operation='LIFECYCLE_DETAIL' THEN
  IF p_side<>'OPS' OR(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input)k) IS DISTINCT FROM ARRAY['tripId']::TEXT[]
   OR jsonb_typeof(p_input->'tripId') IS DISTINCT FROM 'string'
   OR p_input->>'tripId' !~ '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'
   OR p_input->>'tripId'='00000000-0000-0000-0000-000000000000'
  THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  t:=dispatch.linehaul_handover_trip_versioned(p_actor,p_session,p_auth,p_environment,p_side,p_site,(p_input->>'tripId')::UUID,FALSE,p_routed);
  IF t.state='ASSIGNED' THEN PERFORM dispatch.linehaul_handover_current_source_versioned(t.id,p_environment,p_routed);
  ELSE PERFORM dispatch.linehaul_handover_origin_source_versioned(t.id,p_environment,p_routed);END IF;
  RETURN dispatch.linehaul_handover_workspace_versioned(t.id,t.version,p_actor,p_session,p_auth,p_side,p_environment,p_routed);
 ELSIF p_operation='DETAIL' THEN
  IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input) k) IS DISTINCT FROM ARRAY['tripId']::TEXT[] THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  t:=dispatch.linehaul_handover_trip_versioned(p_actor,p_session,p_auth,p_environment,p_side,p_site,(p_input->>'tripId')::UUID,FALSE,p_routed);
  PERFORM dispatch.linehaul_handover_current_source_versioned(t.id,p_environment,p_routed);
  RETURN dispatch.linehaul_handover_workspace_versioned(t.id,t.version,p_actor,p_session,p_auth,p_side,p_environment,p_routed);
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
 IF NOT p_routed THEN PERFORM dispatch.linehaul_reroute_legacy_guard(CASE WHEN p_side='COURIER' THEN p_actor END,
  CASE WHEN p_side='OPS' THEN p_site END,p_input,TRUE);END IF;
 FOR t IN SELECT lt.* FROM dispatch.linehaul_trip lt JOIN dispatch.linehaul_trip_assignment a ON a.id=lt.assignment_id
  WHERE(p_side='OPS' AND lt.origin_site_id=p_site OR p_side='COURIER' AND a.driver_id=p_actor) ORDER BY lt.id LOOP
  IF p_side='COURIER' AND NOT dispatch.linehaul_handover_courier_allowed_versioned(p_actor,p_session,p_auth,p_environment,t.id,FALSE,p_routed) THEN IF p_routed THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';ELSE CONTINUE;END IF;END IF;
  total:=total+1;IF after_id IS NULL OR t.id>after_id THEN seen:=seen+1;IF seen<=page_size THEN items:=items||jsonb_build_array(CASE WHEN p_routed THEN jsonb_build_object('trip',dispatch.linehaul_trip_summary(t.id,t.version),'effectiveRoute',dispatch.linehaul_reroute_effective_json(t.id,t.version))ELSE dispatch.linehaul_trip_summary(t.id,t.version)END);last_id:=t.id;ELSE next_id:=last_id;END IF;END IF;
 END LOOP;
 IF p_side='OPS' THEN RETURN jsonb_build_object('siteId',p_site,'items',items,'total',total,'nextAfter',next_id,'canHandover',dispatch.linehaul_ops_allowed(p_actor,p_site,p_environment,'TRANSFER_HANDOVER'))||(CASE WHEN p_routed THEN jsonb_build_object('schemaVersion','LINEHAUL_HANDOVER_PAGE_ROUTING_2')ELSE '{}'::JSONB END);END IF;
 RETURN jsonb_build_object('items',items,'total',total,'nextAfter',next_id)||(CASE WHEN p_routed THEN jsonb_build_object('schemaVersion','LINEHAUL_HANDOVER_PAGE_ROUTING_2','siteId',NULL,'canHandover',FALSE)ELSE '{}'::JSONB END);
END $$;

CREATE FUNCTION dispatch.linehaul_verify_handover_confirmation_versioned(p_id UUID,p_completed BOOLEAN,p_routed BOOLEAN) RETURNS VOID LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE c dispatch.linehaul_handover_confirmation;t dispatch.linehaul_trip;m dispatch.station_manifest;expected INTEGER;BEGIN
 SELECT * INTO c FROM dispatch.linehaul_handover_confirmation WHERE id=p_id;
 SELECT * INTO t FROM dispatch.linehaul_trip WHERE id=c.trip_id;SELECT * INTO m FROM dispatch.station_manifest WHERE id=t.manifest_id;
 IF c.id IS NULL OR c.assignment_id<>t.assignment_id OR c.seal_id<>t.seal_id
  OR c.trip_version<>t.version-(CASE WHEN p_completed THEN 1 ELSE 0 END)
  OR NOT EXISTS(SELECT 1 FROM dispatch.linehaul_trip_assignment a WHERE a.id=c.assignment_id AND a.version=c.assignment_version)
 THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 PERFORM dispatch.linehaul_handover_admit(c.actor_id,c.session_id,c.security_version,c.environment,c.side,c.site_id,TRUE);
 IF c.side='COURIER' AND NOT dispatch.linehaul_handover_courier_allowed_versioned(c.actor_id,c.session_id,c.security_version,c.environment,t.id,TRUE,p_routed)
 THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 expected:=(SELECT count(*) FROM dispatch.station_manifest_item WHERE revision_id=m.revision_id);
 IF cardinality(c.scan_ids)<>expected+1 OR cardinality(c.scan_ids)<>(SELECT count(DISTINCT v) FROM unnest(c.scan_ids) v)
  OR(SELECT count(*) FROM dispatch.linehaul_handover_scan s WHERE s.id=ANY(c.scan_ids) AND s.kind='SEAL' AND s.scan_value=t.seal_id::TEXT)<>1
  OR EXISTS(SELECT 1 FROM unnest(c.scan_ids) x(id) LEFT JOIN dispatch.linehaul_handover_scan s ON s.id=x.id
   WHERE s.id IS NULL OR ROW(s.trip_id,s.trip_version,s.assignment_id,s.assignment_version,s.actor_id,s.session_id,s.security_version,s.side,s.site_id,s.environment,s.seal_id)
    IS DISTINCT FROM ROW(c.trip_id,c.trip_version,c.assignment_id,c.assignment_version,c.actor_id,c.session_id,c.security_version,c.side,c.site_id,c.environment,c.seal_id)
    OR s.recorded_at>c.confirmed_at)
  OR EXISTS(SELECT 1 FROM dispatch.station_manifest_item i WHERE i.revision_id=m.revision_id AND NOT EXISTS(
    SELECT 1 FROM dispatch.linehaul_handover_scan s WHERE s.id=ANY(c.scan_ids) AND s.kind='PARCEL' AND s.parcel_id=i.parcel_id AND s.shipment_id=i.shipment_id))
 THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
END $$;

CREATE FUNCTION dispatch.linehaul_handover_command_versioned(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_side TEXT,p_site UUID,p_key UUID,p_request UUID,p_operation TEXT,p_input JSONB,p_routed BOOLEAN)
RETURNS JSONB LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;m dispatch.station_manifest;a dispatch.linehaul_trip_assignment;command JSONB;coverage JSONB;replay JSONB;source JSONB;
 record_id UUID:=gen_random_uuid();movement UUID;revision UUID;driver_confirmation UUID;scan_ids UUID[];scan_kind TEXT;value TEXT;parcel UUID;shipment UUID;
 stamp TIMESTAMPTZ;version BIGINT;h BYTEA;audit UUID:=gen_random_uuid();operation TEXT;result JSONB;row RECORD;position BIGINT;BEGIN
 PERFORM dispatch.linehaul_handover_admit(p_actor,p_session,p_auth,p_environment,p_side,p_site,TRUE);
 IF p_key IS NULL OR p_key='00000000-0000-0000-0000-000000000000' OR p_request IS NULL OR p_request='00000000-0000-0000-0000-000000000000'
  OR jsonb_typeof(p_input) IS DISTINCT FROM 'object' OR(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input) k) IS DISTINCT FROM ARRAY['command','coverage']::TEXT[]
 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 command:=p_input->'command';coverage:=p_input->'coverage';PERFORM dispatch.linehaul_handover_validate_versioned(p_operation,command,p_side,p_routed);
 replay:=dispatch.linehaul_handover_read_versioned(p_actor,p_session,p_auth,p_environment,p_side,p_site,'REPLAY',jsonb_build_object('key',p_key,'operation',p_operation,'command',command),p_routed);
 IF replay->'result' IS DISTINCT FROM 'null'::JSONB THEN RETURN replay->'result';END IF;
 t:=dispatch.linehaul_handover_trip_versioned(p_actor,p_session,p_auth,p_environment,p_side,p_site,(command->>'tripId')::UUID,TRUE,p_routed);
 SELECT * INTO m FROM dispatch.station_manifest WHERE id=t.manifest_id FOR UPDATE;
 SELECT * INTO t FROM dispatch.linehaul_trip WHERE id=t.id FOR UPDATE;
 SELECT * INTO a FROM dispatch.linehaul_trip_assignment WHERE id=t.assignment_id;
 IF t.version<>(command->>'expectedVersion')::BIGINT THEN RAISE EXCEPTION 'PRECONDITION_STALE' USING ERRCODE='23514';END IF;
 IF p_routed THEN PERFORM dispatch.linehaul_handover_route_matches(t.id,t.version,command->'routing');END IF;
 IF t.state<>'ASSIGNED' THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 FOR row IN SELECT i.parcel_id FROM dispatch.station_manifest_item i WHERE i.revision_id=m.revision_id ORDER BY i.parcel_id LOOP
  PERFORM 1 FROM dispatch.pilot_custody WHERE parcel_id=row.parcel_id FOR UPDATE;
 END LOOP;
 source:=dispatch.linehaul_source(t.origin_site_id,t.manifest_id,t.manifest_version,t.seal_id,p_environment,p_side='OPS' AND p_operation='CONFIRM'AND NOT p_routed);
 IF p_side='OPS' AND p_operation='CONFIRM' THEN PERFORM dispatch.station_require_coverage_window(coverage);IF p_routed THEN PERFORM dispatch.linehaul_handover_effective_route_current(t.id,p_environment);END IF;
 ELSIF coverage IS DISTINCT FROM 'null'::JSONB THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 stamp:=clock_timestamp();version:=t.version;operation:='HANDOVER_'||p_side||'_'||p_operation;
 h:=sha256(convert_to(jsonb_build_array(CASE WHEN p_routed THEN 'LINEHAUL_HANDOVER_ROUTING_2'ELSE 'LINEHAUL_HANDOVER_V1'END,p_side,p_actor,t.origin_site_id,p_operation,command)::TEXT,'UTF8'));
 IF p_operation='SCAN' THEN
  scan_kind:=command->'scan'->>'kind';value:=command->'scan'->>'value';
  IF scan_kind='SEAL' THEN IF value<>t.seal_id::TEXT THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
  ELSE parcel:=substring(value FROM 6)::UUID;
   SELECT i.shipment_id INTO shipment FROM dispatch.station_manifest_item i WHERE i.revision_id=m.revision_id AND i.parcel_id=parcel;
   IF shipment IS NULL THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
  END IF;
  IF EXISTS(SELECT 1 FROM dispatch.linehaul_handover_scan s WHERE s.assignment_id=a.id AND(NOT p_routed OR s.trip_version=t.version)AND s.actor_id=p_actor AND s.session_id=p_session AND s.kind=scan_kind AND s.scan_value=value)
  THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
  INSERT INTO dispatch.linehaul_handover_scan VALUES(record_id,t.id,t.version,a.id,a.version,p_actor,p_session,p_auth,t.origin_site_id,p_environment,p_side,scan_kind,value,t.seal_id,parcel,shipment,p_key,stamp);
 ELSE
  SELECT array_agg(s.id ORDER BY s.kind,s.parcel_id,s.id) INTO scan_ids FROM dispatch.linehaul_handover_scan s
   WHERE s.trip_id=t.id AND s.trip_version=t.version AND s.assignment_id=a.id AND s.actor_id=p_actor AND s.session_id=p_session AND s.security_version=p_auth AND s.side=p_side;
  IF scan_ids IS NULL OR EXISTS(SELECT 1 FROM dispatch.linehaul_handover_confirmation c WHERE c.assignment_id=a.id AND(NOT p_routed OR c.trip_version=t.version)AND c.actor_id=p_actor AND c.session_id=p_session AND c.side=p_side)
  THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
  INSERT INTO dispatch.linehaul_handover_confirmation VALUES(record_id,t.id,t.version,a.id,a.version,p_actor,p_session,p_auth,t.origin_site_id,p_environment,p_side,t.seal_id,scan_ids,
   CASE WHEN p_side='COURIER' THEN TRUE END,CASE WHEN p_side='COURIER' THEN TRUE END,p_key,stamp);
  PERFORM dispatch.linehaul_verify_handover_confirmation_versioned(record_id,FALSE,p_routed);
  IF p_side='OPS' THEN
   SELECT c.id INTO driver_confirmation FROM dispatch.linehaul_handover_confirmation c WHERE c.trip_id=t.id AND c.assignment_id=a.id AND c.side='COURIER'AND(NOT p_routed OR c.trip_version=t.version)
    AND dispatch.linehaul_handover_courier_allowed_versioned(c.actor_id,c.session_id,c.security_version,p_environment,t.id,TRUE,p_routed) ORDER BY c.confirmed_at DESC,c.id DESC LIMIT 1;
   IF driver_confirmation IS NULL THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
   PERFORM dispatch.linehaul_verify_handover_confirmation_versioned(driver_confirmation,FALSE,p_routed);
   movement:=gen_random_uuid();revision:=gen_random_uuid();version:=t.version+1;
   INSERT INTO dispatch.linehaul_trip_revision VALUES(revision,t.id,version,a.id,p_actor,t.origin_site_id,p_key,stamp,CASE WHEN p_routed THEN t.current_reroute_revision_id END);
   INSERT INTO dispatch.custody_movement VALUES(movement,t.id,version,a.id,t.origin_site_id,a.driver_id,record_id,driver_confirmation,p_environment,stamp);
   INSERT INTO dispatch.custody_movement_item SELECT movement,c.parcel_id,c.shipment_id,c.custody_version,c.custody_version+1 FROM dispatch.pilot_custody c
    JOIN dispatch.station_manifest_item i ON i.parcel_id=c.parcel_id AND i.shipment_id=c.shipment_id WHERE i.revision_id=m.revision_id ORDER BY c.parcel_id;
   UPDATE dispatch.pilot_custody c SET current_holder_kind='COURIER',current_site_code=NULL,current_courier_id=a.driver_id,custody_version=c.custody_version+1,current_movement_id=movement
    FROM dispatch.custody_movement_item i WHERE i.movement_id=movement AND i.parcel_id=c.parcel_id AND i.shipment_id=c.shipment_id;
   UPDATE dispatch.linehaul_trip lt SET version=lt.version+1,revision_id=revision,state='HANDOVER_CONFIRMED',updated_by=p_actor,updated_at=stamp WHERE lt.id=t.id;
   -- All physical writers hold the existing Network lock until COMMIT. A later
   -- position cannot become visible while an earlier movement is uncommitted.
   FOR row IN SELECT i.shipment_id,array_agg(i.parcel_id ORDER BY i.parcel_id) parcels FROM dispatch.custody_movement_item i WHERE i.movement_id=movement GROUP BY i.shipment_id ORDER BY i.shipment_id LOOP
    SELECT coalesce(max(e.position),0)+1 INTO position FROM dispatch.linehaul_shipment_occurrence e;
    INSERT INTO dispatch.linehaul_shipment_occurrence VALUES(gen_random_uuid(),position,row.shipment_id,movement,t.id,'HANDOVER_CONFIRMED',stamp,
     (SELECT s.code FROM dispatch.carrier_site s WHERE s.id=t.origin_site_id),p_environment,row.parcels);
   END LOOP;
  END IF;
 END IF;
 result:=jsonb_build_object('workspace',dispatch.linehaul_handover_workspace_versioned(t.id,version,p_actor,p_session,p_auth,p_side,p_environment,p_routed),
  'receipt',jsonb_build_object('operationId',p_key,'targetId',t.id,'operation',operation,'committedVersion',version,'outcome','COMMITTED','replayed',FALSE));
 INSERT INTO dispatch.station_command_receipt VALUES(p_actor,t.origin_site_id,p_key,p_session,p_auth,p_request,p_environment,operation,
  CASE WHEN p_side='OPS' THEN 'TRANSFER_HANDOVER' ELSE 'LINEHAUL_HANDOVER' END,h,t.id,version,result,
  jsonb_build_object('command',command,'source',source,'coverage',coverage,'recordId',record_id,'movementId',movement),audit,stamp);
 INSERT INTO dispatch.station_command_audit VALUES(audit,p_actor,t.origin_site_id,p_key,p_session,p_auth,p_request,operation,t.id,version,h,stamp);
 RETURN result;
END $$;

CREATE FUNCTION dispatch.linehaul_complete_handover_versioned(p_receipt dispatch.station_command_receipt,p_routed BOOLEAN) RETURNS VOID LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;a dispatch.linehaul_trip_assignment;c dispatch.linehaul_handover_confirmation;s dispatch.linehaul_handover_scan;
 movement dispatch.custody_movement;source JSONB;command JSONB;side TEXT;op TEXT;record_id UUID;expected INTEGER;BEGIN
 side:=CASE WHEN p_receipt.operation IN('HANDOVER_OPS_SCAN','HANDOVER_OPS_CONFIRM') THEN 'OPS' ELSE 'COURIER' END;
 op:=CASE WHEN p_receipt.operation IN('HANDOVER_OPS_SCAN','HANDOVER_COURIER_SCAN') THEN 'SCAN' ELSE 'CONFIRM' END;
 PERFORM dispatch.linehaul_handover_admit(p_receipt.actor_id,p_receipt.session_id,p_receipt.security_version,p_receipt.environment,side,p_receipt.site_id,TRUE);
 t:=dispatch.linehaul_handover_trip_versioned(p_receipt.actor_id,p_receipt.session_id,p_receipt.security_version,p_receipt.environment,side,p_receipt.site_id,p_receipt.target_id,TRUE,p_routed);
 command:=p_receipt.facts->'command';PERFORM dispatch.linehaul_handover_validate_versioned(op,command,side,p_routed);
 IF p_routed THEN PERFORM dispatch.linehaul_handover_route_matches(t.id,(command->>'expectedVersion')::BIGINT,command->'routing');END IF;
 record_id:=(p_receipt.facts->>'recordId')::UUID;source:=dispatch.linehaul_handover_manifest(t.id);
 IF source IS DISTINCT FROM p_receipt.facts->'source' OR(command->>'tripId')::UUID<>t.id
  OR p_receipt.input_digest<>sha256(convert_to(jsonb_build_array(CASE WHEN p_routed THEN 'LINEHAUL_HANDOVER_ROUTING_2'ELSE 'LINEHAUL_HANDOVER_V1'END,side,p_receipt.actor_id,p_receipt.site_id,op,command)::TEXT,'UTF8'))
  OR p_receipt.result->'workspace'->'trip' IS DISTINCT FROM dispatch.linehaul_trip_json(t.id,p_receipt.result_version)
  OR p_receipt.result->'receipt' IS DISTINCT FROM jsonb_build_object('operationId',p_receipt.operation_key,'targetId',t.id,'operation',p_receipt.operation,'committedVersion',p_receipt.result_version,'outcome','COMMITTED','replayed',FALSE)
 THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 IF op='SCAN' THEN
  SELECT * INTO s FROM dispatch.linehaul_handover_scan WHERE id=record_id;
  IF s.id IS NULL OR ROW(s.trip_id,s.actor_id,s.session_id,s.security_version,s.site_id,s.operation_key,s.recorded_at,s.environment,s.side,s.kind,s.scan_value,s.seal_id)
   IS DISTINCT FROM ROW(t.id,p_receipt.actor_id,p_receipt.session_id,p_receipt.security_version,p_receipt.site_id,p_receipt.operation_key,p_receipt.created_at,p_receipt.environment,side,command->'scan'->>'kind',command->'scan'->>'value',t.seal_id)
   OR s.trip_version<>(command->>'expectedVersion')::BIGINT OR s.trip_version<>p_receipt.result_version OR s.assignment_id<>t.assignment_id
   OR(s.kind='PARCEL' AND(s.parcel_id<>substring(s.scan_value FROM 6)::UUID OR NOT EXISTS(SELECT 1 FROM jsonb_array_elements(source->'items') i WHERE(i->>'parcelId')::UUID=s.parcel_id AND(i->>'shipmentId')::UUID=s.shipment_id)))
  THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 ELSE
  SELECT * INTO c FROM dispatch.linehaul_handover_confirmation WHERE id=record_id;
  IF c.id IS NULL OR ROW(c.actor_id,c.session_id,c.security_version,c.operation_key,c.confirmed_at,c.side,c.site_id,c.environment)
   IS DISTINCT FROM ROW(p_receipt.actor_id,p_receipt.session_id,p_receipt.security_version,p_receipt.operation_key,p_receipt.created_at,side,p_receipt.site_id,p_receipt.environment)
   OR c.trip_version<>(command->>'expectedVersion')::BIGINT THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
  PERFORM dispatch.linehaul_verify_handover_confirmation_versioned(c.id,t.state='HANDOVER_CONFIRMED',p_routed);
 END IF;
 IF p_receipt.operation='HANDOVER_OPS_CONFIRM' THEN
  SELECT * INTO movement FROM dispatch.custody_movement WHERE id=(p_receipt.facts->>'movementId')::UUID;
  SELECT * INTO a FROM dispatch.linehaul_trip_assignment WHERE id=t.assignment_id;
  PERFORM dispatch.station_require_coverage_window(p_receipt.facts->'coverage');
  IF p_routed THEN PERFORM dispatch.linehaul_handover_effective_route_current(t.id,p_receipt.environment);END IF;
  IF t.state<>'HANDOVER_CONFIRMED' OR movement.id IS NULL OR movement.trip_id<>t.id OR movement.trip_version<>t.version
   OR p_receipt.result_version<>t.version OR t.version<>c.trip_version+1 OR movement.assignment_id<>a.id OR movement.driver_id<>a.driver_id
   OR movement.ops_confirmation_id<>c.id OR movement.occurred_at<>p_receipt.created_at OR movement.environment<>p_receipt.environment
   OR NOT EXISTS(SELECT 1 FROM dispatch.linehaul_trip_revision r WHERE r.id=t.revision_id AND r.trip_id=t.id AND r.version=t.version AND r.assignment_id=a.id AND r.actor_id=p_receipt.actor_id AND r.operation_key=p_receipt.operation_key AND r.recorded_at=p_receipt.created_at)
  THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
  PERFORM dispatch.linehaul_verify_handover_confirmation_versioned(movement.driver_confirmation_id,TRUE,p_routed);
  expected:=jsonb_array_length(source->'items');
  IF(SELECT count(*) FROM dispatch.custody_movement_item i WHERE i.movement_id=movement.id)<>expected
   OR EXISTS(SELECT 1 FROM jsonb_array_elements(source->'items') x LEFT JOIN dispatch.custody_movement_item i ON i.movement_id=movement.id AND i.parcel_id=(x->>'parcelId')::UUID AND i.shipment_id=(x->>'shipmentId')::UUID
    LEFT JOIN dispatch.pilot_custody held ON held.parcel_id=i.parcel_id AND held.shipment_id=i.shipment_id
    WHERE i.parcel_id IS NULL OR held.current_movement_id<>movement.id OR held.custody_version<>i.current_version OR held.current_holder_kind<>'COURIER' OR held.current_courier_id<>a.driver_id)
   OR(SELECT count(*) FROM dispatch.linehaul_shipment_occurrence e WHERE e.movement_id=movement.id)<>(SELECT count(DISTINCT i.shipment_id) FROM dispatch.custody_movement_item i WHERE i.movement_id=movement.id)
   OR EXISTS(SELECT 1 FROM dispatch.linehaul_shipment_occurrence e WHERE e.movement_id=movement.id AND(e.trip_id<>t.id OR e.occurred_at<>movement.occurred_at OR e.environment<>movement.environment
    OR e.site_code<>(SELECT code FROM dispatch.carrier_site WHERE id=t.origin_site_id)
    OR e.parcel_ids IS DISTINCT FROM ARRAY(SELECT i.parcel_id FROM dispatch.custody_movement_item i WHERE i.movement_id=movement.id AND i.shipment_id=e.shipment_id ORDER BY i.parcel_id)))
  THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 END IF;
 IF NOT EXISTS(SELECT 1 FROM dispatch.station_command_audit audit WHERE audit.id=p_receipt.audit_id AND
  ROW(audit.actor_id,audit.site_id,audit.operation_key,audit.session_id,audit.security_version,audit.request_id,audit.operation,audit.target_id,audit.result_version,audit.input_digest,audit.occurred_at)
  IS NOT DISTINCT FROM ROW(p_receipt.actor_id,p_receipt.site_id,p_receipt.operation_key,p_receipt.session_id,p_receipt.security_version,p_receipt.request_id,p_receipt.operation,p_receipt.target_id,p_receipt.result_version,p_receipt.input_digest,p_receipt.created_at))
 THEN RAISE EXCEPTION 'MANDATORY_AUDIT_REQUIRED' USING ERRCODE='23514';END IF;
END $$;


CREATE OR REPLACE FUNCTION dispatch.linehaul_complete_handover(p_receipt dispatch.station_command_receipt)RETURNS VOID LANGUAGE sql SET search_path=pg_catalog AS $$
 SELECT dispatch.linehaul_complete_handover_versioned(p_receipt,p_receipt.facts->'command'?'routing') $$;
CREATE OR REPLACE FUNCTION dispatch.linehaul_handover_read(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_side TEXT,p_site UUID,p_operation TEXT,p_input JSONB)RETURNS JSONB LANGUAGE sql SET search_path=pg_catalog AS $$
 SELECT dispatch.linehaul_handover_read_versioned(p_actor,p_session,p_auth,p_environment,p_side,p_site,
 CASE WHEN p_operation IN('LIST_ROUTING_2','DETAIL_ROUTING_2','LIFECYCLE_DETAIL_ROUTING_2','COMMAND_ROUTING_2','REPLAY_ROUTING_2')THEN left(p_operation,-10)ELSE p_operation END,p_input,
 p_operation IN('LIST_ROUTING_2','DETAIL_ROUTING_2','LIFECYCLE_DETAIL_ROUTING_2','COMMAND_ROUTING_2','REPLAY_ROUTING_2')) $$;
CREATE OR REPLACE FUNCTION dispatch.linehaul_handover_command(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_side TEXT,p_site UUID,p_key UUID,p_request UUID,p_operation TEXT,p_input JSONB)RETURNS JSONB LANGUAGE sql SET search_path=pg_catalog AS $$
 SELECT dispatch.linehaul_handover_command_versioned(p_actor,p_session,p_auth,p_environment,p_side,p_site,p_key,p_request,
 CASE WHEN p_operation IN('SCAN_ROUTING_2','CONFIRM_ROUTING_2')THEN left(p_operation,-10)ELSE p_operation END,p_input,p_operation IN('SCAN_ROUTING_2','CONFIRM_ROUTING_2')) $$;


DO $$ DECLARE f RECORD;BEGIN FOR f IN SELECT p.oid::regprocedure AS signature FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname='dispatch'AND p.proname IN('linehaul_handover_route_matches','linehaul_handover_only_reroutes_between','linehaul_handover_effective_destination','linehaul_handover_effective_route_current','linehaul_handover_courier_allowed_versioned','linehaul_handover_trip_versioned','linehaul_handover_validate_versioned','linehaul_handover_origin_source_versioned','linehaul_handover_current_source_versioned','linehaul_handover_workspace_versioned','linehaul_handover_read_versioned','linehaul_verify_handover_confirmation_versioned','linehaul_handover_command_versioned','linehaul_complete_handover_versioned')LOOP EXECUTE format('REVOKE ALL ON FUNCTION %s FROM PUBLIC,"${runtimeRole}"',f.signature);END LOOP;END $$;
