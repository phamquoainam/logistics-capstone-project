-- Accepted actual reroute: explicit route-bound Transport through existing entrypoints.
-- One versioned core, no custody transition, immutable event/route history.
DO $$ DECLARE owner_name NAME;BEGIN
 SELECT pg_get_userbyid(nspowner) INTO owner_name FROM pg_namespace WHERE nspname='dispatch';
 IF NOT EXISTS(SELECT 1 FROM pg_roles WHERE rolname=owner_name AND NOT rolcanlogin AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
 OR pg_has_role('${runtimeRole}',owner_name,'MEMBER') THEN RAISE EXCEPTION 'LINEHAUL_NOLOGIN_OWNER_REQUIRED' USING ERRCODE='42501';END IF;
END $$;
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch'));END $$;

CREATE FUNCTION dispatch.linehaul_transport_allowed_versioned(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_trip UUID,p_routed BOOLEAN)
RETURNS BOOLEAN LANGUAGE sql SET search_path=pg_catalog AS $$
 SELECT coalesce(identity.linehaul_courier_session_bound(p_actor,p_session,p_auth,p_environment)
  AND EXISTS(SELECT 1 FROM dispatch.linehaul_trip t JOIN dispatch.linehaul_trip_assignment a ON a.id=t.assignment_id
   WHERE t.id=p_trip AND a.driver_id=p_actor AND dispatch.linehaul_driver(p_actor,p_environment,t.origin_site_id,CASE WHEN p_routed THEN dispatch.linehaul_handover_effective_destination(t.id)ELSE t.destination_site_id END) IS NOT NULL
    AND NOT EXISTS(SELECT 1 FROM unnest(ARRAY[t.origin_site_id,CASE WHEN p_routed THEN dispatch.linehaul_handover_effective_destination(t.id)ELSE t.destination_site_id END]) endpoint(id)
     WHERE NOT EXISTS(SELECT 1 FROM dispatch.operational_site_assignment g WHERE g.account_id=p_actor AND g.site_id=endpoint.id
      AND g.permission='LINEHAUL_TRANSPORT' AND g.state='ACTIVE' AND g.effective_from<=clock_timestamp() AND g.effective_to>clock_timestamp()))),FALSE)
$$;

CREATE FUNCTION dispatch.linehaul_transport_trip_versioned(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_trip UUID,p_routed BOOLEAN)
RETURNS dispatch.linehaul_trip LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;BEGIN
 SELECT lt.* INTO t FROM dispatch.linehaul_trip lt JOIN dispatch.linehaul_trip_assignment a ON a.id=lt.assignment_id
  WHERE lt.id=p_trip AND a.driver_id=p_actor;
 IF t.id IS NULL THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 IF NOT dispatch.linehaul_transport_allowed_versioned(p_actor,p_session,p_auth,p_environment,t.id,p_routed)
 THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 IF p_routed THEN PERFORM dispatch.linehaul_reroute_effective_json(t.id,t.version);ELSE PERFORM dispatch.linehaul_reroute_legacy_guard(p_actor,NULL,jsonb_build_object('tripId',t.id),FALSE);END IF;
 RETURN t;
END $$;

CREATE FUNCTION dispatch.linehaul_validate_transport_versioned(p_operation TEXT,p_input JSONB,p_routed BOOLEAN)
RETURNS VOID LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE reference JSONB;BEGIN
 PERFORM dispatch.linehaul_validate_transport_command(p_operation,CASE WHEN p_routed THEN p_input-'routing'ELSE p_input END);
 IF NOT p_routed THEN RETURN;END IF;
 IF(SELECT array_agg(k ORDER BY k)FROM jsonb_object_keys(p_input)k)IS DISTINCT FROM ARRAY['expectedVersion','routing','tripId']::TEXT[]
 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 reference:=p_input->'routing';
 IF jsonb_typeof(reference)IS DISTINCT FROM 'object'
 OR(SELECT array_agg(k ORDER BY k)FROM jsonb_object_keys(reference)k)IS DISTINCT FROM ARRAY['routeRevisionId','routeVersion']::TEXT[]
 OR jsonb_typeof(reference->'routeVersion')IS DISTINCT FROM 'number' OR reference->>'routeVersion'!~'^(0|[1-9][0-9]{0,15})$'
 OR(reference->>'routeVersion')::BIGINT NOT BETWEEN 0 AND 9007199254740991
 OR((reference->>'routeVersion')::BIGINT=0 AND reference->'routeRevisionId'IS DISTINCT FROM 'null'::JSONB)
 OR((reference->>'routeVersion')::BIGINT>0 AND(jsonb_typeof(reference->'routeRevisionId')IS DISTINCT FROM 'string'
 OR reference->>'routeRevisionId'!~'^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$' OR reference->>'routeRevisionId'='00000000-0000-0000-0000-000000000000'))
 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
END $$;

CREATE FUNCTION dispatch.linehaul_transport_workspace_versioned(p_trip UUID,p_version BIGINT,p_routed BOOLEAN) RETURNS JSONB LANGUAGE plpgsql SET search_path=pg_catalog AS $$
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
  'canArrive',trip->>'state'='IN_TRANSIT' AND cardinality(held)=jsonb_array_length(trip->'items'))
 ||CASE WHEN p_routed THEN jsonb_build_object('schemaVersion','LINEHAUL_TRANSPORT_ROUTING_2',
 'effectiveRoute',dispatch.linehaul_reroute_effective_json(p_trip,p_version),
 'departureRoute',CASE WHEN departure IS NOT NULL THEN dispatch.linehaul_reroute_effective_json(p_trip,(SELECT e.trip_version FROM dispatch.linehaul_transport_event e WHERE e.id=departure))ELSE NULL END,
 'arrivalRoute',CASE WHEN arrival IS NOT NULL THEN dispatch.linehaul_reroute_effective_json(p_trip,(SELECT e.trip_version FROM dispatch.linehaul_transport_event e WHERE e.id=arrival))ELSE NULL END)ELSE '{}'::JSONB END;
END $$;

CREATE FUNCTION dispatch.linehaul_transport_source_versioned(p_trip UUID,p_environment TEXT,p_routed BOOLEAN)
RETURNS VOID LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;a dispatch.linehaul_trip_assignment;h dispatch.custody_movement;d dispatch.linehaul_transport_event;e dispatch.linehaul_transport_event;BEGIN
 IF NOT p_routed THEN RETURN;END IF;
 SELECT * INTO t FROM dispatch.linehaul_trip WHERE id=p_trip;
 IF t.state='ASSIGNED' THEN PERFORM dispatch.linehaul_source(t.origin_site_id,t.manifest_id,t.manifest_version,t.seal_id,p_environment,FALSE);RETURN;END IF;
 PERFORM dispatch.linehaul_handover_origin_source_versioned(t.id,p_environment,TRUE);
 SELECT * INTO a FROM dispatch.linehaul_trip_assignment WHERE id=t.assignment_id;
 SELECT * INTO h FROM dispatch.custody_movement WHERE trip_id=t.id AND movement_kind='OUTBOUND_HANDOVER';
 SELECT * INTO d FROM dispatch.linehaul_transport_event WHERE trip_id=t.id AND kind='DEPART';
 SELECT * INTO e FROM dispatch.linehaul_transport_event WHERE trip_id=t.id AND kind='ARRIVE';
 IF t.state='HANDOVER_CONFIRMED' THEN
  IF d.id IS NOT NULL OR e.id IS NOT NULL OR NOT dispatch.linehaul_handover_only_reroutes_between(t.id,h.trip_version,t.version,a.id)
  THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;RETURN;
 END IF;
 IF d.id IS NULL OR d.assignment_id<>a.id OR d.assignment_version<>a.version OR d.handover_id<>h.id OR d.environment<>p_environment
 OR d.occurred_at<h.occurred_at OR NOT dispatch.linehaul_handover_only_reroutes_between(t.id,h.trip_version,d.trip_version-1,a.id)
 THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 IF t.state='IN_TRANSIT' THEN
  IF e.id IS NOT NULL OR NOT dispatch.linehaul_handover_only_reroutes_between(t.id,d.trip_version,t.version,a.id)
  THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 ELSE
  IF t.state NOT IN('ARRIVED','RECEIVING','RECEIVED') OR e.id IS NULL OR e.assignment_id<>a.id OR e.assignment_version<>a.version OR e.handover_id<>h.id
  OR e.departure_event_id<>d.id OR e.environment<>p_environment OR e.occurred_at<d.occurred_at
  OR NOT dispatch.linehaul_handover_only_reroutes_between(t.id,d.trip_version,e.trip_version-1,a.id)
  OR(t.state='ARRIVED' AND e.trip_version<>t.version)
  THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 END IF;
END $$;

CREATE FUNCTION dispatch.linehaul_transport_read_versioned(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_mode TEXT,p_input JSONB,p_routed BOOLEAN)
RETURNS JSONB LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;r dispatch.station_command_receipt;trip UUID;key UUID;command JSONB;
 page_size INTEGER;after_id UUID;items JSONB:='[]'::JSONB;seen BIGINT:=0;total BIGINT:=0;last_id UUID;next_id UUID;BEGIN
 PERFORM dispatch.linehaul_transport_admit(p_actor,p_session,p_auth,p_environment);
 IF p_mode IS NULL OR p_mode NOT IN('LIST','DETAIL','COMMAND','REPLAY') OR jsonb_typeof(p_input) IS DISTINCT FROM 'object'
 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 IF p_mode='DETAIL' THEN
  IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input)k) IS DISTINCT FROM ARRAY['tripId']::TEXT[]
   OR jsonb_typeof(p_input->'tripId') IS DISTINCT FROM 'string' OR(p_input->>'tripId')::UUID='00000000-0000-0000-0000-000000000000'
  THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  t:=dispatch.linehaul_transport_trip_versioned(p_actor,p_session,p_auth,p_environment,(p_input->>'tripId')::UUID,p_routed);
  PERFORM dispatch.linehaul_transport_source_versioned(t.id,p_environment,p_routed);
  RETURN dispatch.linehaul_transport_workspace_versioned(t.id,t.version,p_routed);
 ELSIF p_mode IN('COMMAND','REPLAY') THEN
  IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input)k) IS DISTINCT FROM
   (CASE WHEN p_mode='COMMAND' THEN ARRAY['key']::TEXT[] ELSE ARRAY['command','key','operation']::TEXT[] END)
   OR jsonb_typeof(p_input->'key') IS DISTINCT FROM 'string' OR(p_input->>'key')::UUID='00000000-0000-0000-0000-000000000000'
  THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  key:=(p_input->>'key')::UUID;
  IF p_mode='REPLAY' THEN
   command:=p_input->'command';PERFORM dispatch.linehaul_validate_transport_versioned(p_input->>'operation',command,p_routed);
   t:=dispatch.linehaul_transport_trip_versioned(p_actor,p_session,p_auth,p_environment,(command->>'tripId')::UUID,p_routed);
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
  t:=dispatch.linehaul_transport_trip_versioned(p_actor,p_session,p_auth,p_environment,r.target_id,p_routed);
  IF r.environment<>p_environment OR(r.result#>>'{workspace,schemaVersion}'IS DISTINCT FROM CASE WHEN p_routed THEN 'LINEHAUL_TRANSPORT_ROUTING_2'ELSE 'LINEHAUL_TRANSPORT_1'END) OR(p_mode='REPLAY' AND(r.operation<>'TRANSPORT_'||(p_input->>'operation') OR r.facts->'command' IS DISTINCT FROM command))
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
 IF NOT p_routed THEN PERFORM dispatch.linehaul_reroute_legacy_guard(p_actor,NULL,p_input,TRUE);END IF;
 FOR t IN SELECT lt.* FROM dispatch.linehaul_trip lt JOIN dispatch.linehaul_trip_assignment a ON a.id=lt.assignment_id WHERE a.driver_id=p_actor ORDER BY lt.id LOOP
  IF NOT dispatch.linehaul_transport_allowed_versioned(p_actor,p_session,p_auth,p_environment,t.id,p_routed)THEN IF p_routed THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';ELSE CONTINUE;END IF;END IF;
  IF p_routed THEN PERFORM dispatch.linehaul_reroute_effective_json(t.id,t.version);END IF;
  total:=total+1;
  IF after_id IS NULL OR t.id>after_id THEN
   seen:=seen+1;IF seen<=page_size THEN items:=items||jsonb_build_array(CASE WHEN p_routed THEN jsonb_build_object('trip',dispatch.linehaul_lifecycle_summary(t.id,t.version),'effectiveRoute',dispatch.linehaul_reroute_effective_json(t.id,t.version))ELSE dispatch.linehaul_lifecycle_summary(t.id,t.version)END);last_id:=t.id;ELSE next_id:=last_id;END IF;
  END IF;
 END LOOP;
 RETURN jsonb_build_object('items',items,'total',total,'nextAfter',next_id)||CASE WHEN p_routed THEN jsonb_build_object('schemaVersion','LINEHAUL_TRANSPORT_PAGE_ROUTING_2')ELSE '{}'::JSONB END;
END $$;

CREATE FUNCTION dispatch.linehaul_transport_command_versioned(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_key UUID,p_request UUID,p_operation TEXT,p_input JSONB,p_routed BOOLEAN)
RETURNS JSONB LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;a dispatch.linehaul_trip_assignment;m dispatch.station_manifest;handover dispatch.custody_movement;
 departure dispatch.linehaul_transport_event;replay JSONB;event UUID:=gen_random_uuid();revision UUID:=gen_random_uuid();audit UUID:=gen_random_uuid();
 stamp TIMESTAMPTZ;result JSONB;hash BYTEA;position BIGINT;item RECORD;BEGIN
 PERFORM dispatch.linehaul_transport_admit(p_actor,p_session,p_auth,p_environment);
 IF p_key IS NULL OR p_key='00000000-0000-0000-0000-000000000000' OR p_request IS NULL OR p_request='00000000-0000-0000-0000-000000000000'
 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 PERFORM dispatch.linehaul_validate_transport_versioned(p_operation,p_input,p_routed);
 replay:=dispatch.linehaul_transport_read_versioned(p_actor,p_session,p_auth,p_environment,'REPLAY',jsonb_build_object('key',p_key,'operation',p_operation,'command',p_input),p_routed);
 IF replay->'result' IS DISTINCT FROM 'null'::JSONB THEN RETURN replay->'result';END IF;
 t:=dispatch.linehaul_transport_trip_versioned(p_actor,p_session,p_auth,p_environment,(p_input->>'tripId')::UUID,p_routed);
 SELECT * INTO t FROM dispatch.linehaul_trip WHERE id=t.id FOR UPDATE;
 SELECT * INTO a FROM dispatch.linehaul_trip_assignment WHERE id=t.assignment_id;
 SELECT * INTO m FROM dispatch.station_manifest WHERE id=t.manifest_id;
 IF t.version<>(p_input->>'expectedVersion')::BIGINT THEN RAISE EXCEPTION 'PRECONDITION_STALE' USING ERRCODE='23514';END IF;
 IF p_routed THEN PERFORM dispatch.linehaul_handover_route_matches(t.id,t.version,p_input->'routing');PERFORM dispatch.linehaul_handover_effective_route_current(t.id,p_environment);END IF;
 PERFORM dispatch.linehaul_transport_source_versioned(t.id,p_environment,p_routed);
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
  IF departure.id IS NULL OR departure.assignment_id<>a.id OR departure.handover_id<>handover.id OR departure.occurred_at>stamp OR (CASE WHEN p_routed THEN NOT dispatch.linehaul_handover_only_reroutes_between(t.id,departure.trip_version,t.version,a.id)ELSE departure.trip_version<>t.version END)
  THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 END IF;
 INSERT INTO dispatch.linehaul_trip_revision(id,trip_id,version,assignment_id,actor_id,site_id,operation_key,recorded_at,reroute_revision_id)
 VALUES(revision,t.id,t.version+1,a.id,p_actor,t.origin_site_id,p_key,stamp,t.current_reroute_revision_id);
 INSERT INTO dispatch.linehaul_transport_event(id,trip_id,trip_version,assignment_id,assignment_version,receipt_site_id,destination_site_id,seal_id,
 kind,actor_id,session_id,security_version,request_id,environment,operation_key,occurred_at,handover_id,departure_event_id,reroute_revision_id)
 VALUES(event,t.id,t.version+1,a.id,a.version,t.origin_site_id,CASE WHEN p_routed THEN dispatch.linehaul_handover_effective_destination(t.id)ELSE t.destination_site_id END,t.seal_id,
 p_operation,p_actor,p_session,p_auth,p_request,p_environment,p_key,stamp,handover.id,departure.id,t.current_reroute_revision_id);
 UPDATE dispatch.linehaul_trip trip SET version=t.version+1,revision_id=revision,state=CASE WHEN p_operation='DEPART' THEN 'IN_TRANSIT' ELSE 'ARRIVED' END,
  updated_by=p_actor,updated_at=stamp WHERE trip.id=t.id;
 -- No custody UPDATE: milestones are actual Driver attestations, not receiving.
 FOR item IN SELECT i.shipment_id,array_agg(i.parcel_id ORDER BY i.parcel_id) parcels FROM dispatch.custody_movement_item i
  WHERE i.movement_id=handover.id GROUP BY i.shipment_id ORDER BY i.shipment_id LOOP
  SELECT coalesce(max(e.position),0)+1 INTO position FROM dispatch.linehaul_shipment_occurrence e;
  INSERT INTO dispatch.linehaul_shipment_occurrence VALUES(gen_random_uuid(),position,item.shipment_id,handover.id,t.id,
   CASE WHEN p_operation='DEPART' THEN 'DEPARTED' ELSE 'ARRIVED' END,stamp,
   (SELECT site.code FROM dispatch.carrier_site site WHERE site.id=CASE WHEN p_operation='DEPART' THEN t.origin_site_id ELSE CASE WHEN p_routed THEN dispatch.linehaul_handover_effective_destination(t.id)ELSE t.destination_site_id END END),
   p_environment,item.parcels,event,NULL);
 END LOOP;
 hash:=sha256(convert_to(jsonb_build_array(CASE WHEN p_routed THEN 'LINEHAUL_TRANSPORT_ROUTING_2'ELSE 'LINEHAUL_TRANSPORT_V1'END,p_actor,p_environment,p_operation,p_input)::TEXT,'UTF8'));
 result:=jsonb_build_object('workspace',dispatch.linehaul_transport_workspace_versioned(t.id,t.version+1,p_routed),
  'receipt',jsonb_build_object('operationId',p_key,'targetId',t.id,'operation','TRANSPORT_'||p_operation,'committedVersion',t.version+1,'outcome','COMMITTED','replayed',FALSE));
 INSERT INTO dispatch.station_command_receipt VALUES(p_actor,t.origin_site_id,p_key,p_session,p_auth,p_request,p_environment,'TRANSPORT_'||p_operation,
  'LINEHAUL_TRANSPORT',hash,t.id,t.version+1,result,jsonb_build_object('command',p_input,'eventId',event,'handoverId',handover.id),audit,stamp);
 INSERT INTO dispatch.station_command_audit VALUES(audit,p_actor,t.origin_site_id,p_key,p_session,p_auth,p_request,'TRANSPORT_'||p_operation,t.id,t.version+1,hash,stamp);
 RETURN result;
END $$;

CREATE FUNCTION dispatch.linehaul_complete_transport_versioned(p_receipt dispatch.station_command_receipt,p_routed BOOLEAN)
RETURNS VOID LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;a dispatch.linehaul_trip_assignment;r dispatch.linehaul_trip_revision;
 event dispatch.linehaul_transport_event;handover dispatch.custody_movement;departure dispatch.linehaul_transport_event;
 m dispatch.station_manifest;expected INTEGER;kind TEXT;BEGIN
 IF p_receipt.operation NOT IN('TRANSPORT_DEPART','TRANSPORT_ARRIVE') OR p_receipt.permission<>'LINEHAUL_TRANSPORT'
 THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 kind:=substring(p_receipt.operation FROM 11);
 IF p_routed THEN PERFORM dispatch.linehaul_handover_route_matches(p_receipt.target_id,p_receipt.result_version-1,p_receipt.facts->'command'->'routing');PERFORM dispatch.linehaul_handover_effective_route_current(p_receipt.target_id,p_receipt.environment);END IF;
 PERFORM dispatch.linehaul_transport_admit(p_receipt.actor_id,p_receipt.session_id,p_receipt.security_version,p_receipt.environment);
 PERFORM dispatch.linehaul_validate_transport_versioned(kind,p_receipt.facts->'command',p_routed);
 t:=dispatch.linehaul_transport_trip_versioned(p_receipt.actor_id,p_receipt.session_id,p_receipt.security_version,p_receipt.environment,p_receipt.target_id,p_routed);
 SELECT * INTO a FROM dispatch.linehaul_trip_assignment WHERE id=t.assignment_id;
 SELECT * INTO r FROM dispatch.linehaul_trip_revision WHERE id=t.revision_id;
 SELECT * INTO event FROM dispatch.linehaul_transport_event WHERE id=(p_receipt.facts->>'eventId')::UUID;
 SELECT * INTO handover FROM dispatch.custody_movement WHERE id=event.handover_id AND movement_kind='OUTBOUND_HANDOVER';
 SELECT * INTO m FROM dispatch.station_manifest WHERE id=t.manifest_id;
 IF event.id IS NULL OR handover.id IS NULL OR r.id IS NULL OR a.id IS NULL OR m.id IS NULL
  OR(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_receipt.facts)k) IS DISTINCT FROM ARRAY['command','eventId','handoverId']::TEXT[]
  OR event.kind<>kind OR event.trip_id<>t.id OR event.trip_version<>t.version
  OR event.assignment_id<>a.id OR event.assignment_version<>a.version OR event.seal_id<>t.seal_id
  OR event.receipt_site_id<>t.origin_site_id OR event.destination_site_id<>(CASE WHEN p_routed THEN dispatch.linehaul_handover_effective_destination(t.id)ELSE t.destination_site_id END)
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
  OR p_receipt.input_digest<>sha256(convert_to(jsonb_build_array(CASE WHEN p_routed THEN 'LINEHAUL_TRANSPORT_ROUTING_2'ELSE 'LINEHAUL_TRANSPORT_V1'END,p_receipt.actor_id,p_receipt.environment,kind,p_receipt.facts->'command')::TEXT,'UTF8'))
 THEN RAISE EXCEPTION 'TRANSPORT_COMMAND_RECEIPT_REQUIRED' USING ERRCODE='23514';END IF;
 IF kind='DEPART' THEN
  IF t.state<>'IN_TRANSIT' OR event.departure_event_id IS NOT NULL OR (CASE WHEN p_routed THEN NOT dispatch.linehaul_handover_only_reroutes_between(t.id,handover.trip_version,event.trip_version-1,a.id)ELSE event.trip_version<>handover.trip_version+1 END) OR event.occurred_at<handover.occurred_at
  THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 ELSE
  SELECT * INTO departure FROM dispatch.linehaul_transport_event WHERE id=event.departure_event_id;
  IF t.state<>'ARRIVED' OR departure.id IS NULL OR departure.kind<>'DEPART' OR departure.trip_id<>t.id
   OR departure.assignment_id<>a.id OR departure.assignment_version<>a.version OR departure.handover_id<>handover.id
   OR (CASE WHEN p_routed THEN NOT dispatch.linehaul_handover_only_reroutes_between(t.id,departure.trip_version,event.trip_version-1,a.id)ELSE departure.trip_version<>event.trip_version-1 END) OR departure.occurred_at>event.occurred_at OR departure.environment<>event.environment
  THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 END IF;
 PERFORM dispatch.linehaul_handover_manifest(t.id);
 IF p_routed THEN PERFORM dispatch.linehaul_handover_origin_source_versioned(t.id,p_receipt.environment,TRUE);END IF;
 expected:=(SELECT count(*) FROM dispatch.station_manifest_item i WHERE i.revision_id=m.revision_id);
 IF cardinality(dispatch.linehaul_transport_held(t.id))<>expected OR expected NOT BETWEEN 1 AND 200
  OR(SELECT count(*) FROM dispatch.linehaul_shipment_occurrence e WHERE e.transport_event_id=event.id)
   <>(SELECT count(DISTINCT i.shipment_id) FROM dispatch.station_manifest_item i WHERE i.revision_id=m.revision_id)
  OR EXISTS(SELECT 1 FROM dispatch.linehaul_shipment_occurrence e WHERE e.transport_event_id=event.id AND(
   e.trip_id<>t.id OR e.movement_id<>handover.id OR e.receiving_receipt_id IS NOT NULL OR e.environment<>p_receipt.environment
   OR e.event_type<>CASE WHEN kind='DEPART' THEN 'DEPARTED' ELSE 'ARRIVED' END OR e.occurred_at<>event.occurred_at
   OR e.site_code<>(SELECT site.code FROM dispatch.carrier_site site WHERE site.id=CASE WHEN kind='DEPART' THEN t.origin_site_id ELSE CASE WHEN p_routed THEN dispatch.linehaul_handover_effective_destination(t.id)ELSE t.destination_site_id END END)
   OR e.parcel_ids IS DISTINCT FROM ARRAY(SELECT i.parcel_id FROM dispatch.station_manifest_item i WHERE i.revision_id=m.revision_id AND i.shipment_id=e.shipment_id ORDER BY i.parcel_id)))
 THEN RAISE EXCEPTION 'TRANSPORT_EXACT_SOURCE_REQUIRED' USING ERRCODE='23514';END IF;
 IF p_receipt.result->'workspace' IS DISTINCT FROM dispatch.linehaul_transport_workspace_versioned(t.id,t.version,p_routed)
  OR p_receipt.result->'receipt' IS DISTINCT FROM jsonb_build_object('operationId',p_receipt.operation_key,'targetId',t.id,
   'operation',p_receipt.operation,'committedVersion',t.version,'outcome','COMMITTED','replayed',FALSE)
 THEN RAISE EXCEPTION 'TRANSPORT_RESULT_REQUIRED' USING ERRCODE='23514';END IF;
 IF NOT EXISTS(SELECT 1 FROM dispatch.station_command_audit audit WHERE audit.id=p_receipt.audit_id
  AND ROW(audit.actor_id,audit.site_id,audit.operation_key,audit.session_id,audit.security_version,audit.request_id,audit.operation,audit.target_id,audit.result_version,audit.input_digest,audit.occurred_at)
   IS NOT DISTINCT FROM ROW(p_receipt.actor_id,p_receipt.site_id,p_receipt.operation_key,p_receipt.session_id,p_receipt.security_version,p_receipt.request_id,p_receipt.operation,p_receipt.target_id,p_receipt.result_version,p_receipt.input_digest,p_receipt.created_at)
  AND audit.xmin::TEXT=pg_current_xact_id()::TEXT)
 THEN RAISE EXCEPTION 'MANDATORY_AUDIT_REQUIRED' USING ERRCODE='23514';END IF;
END $$;

CREATE OR REPLACE FUNCTION dispatch.linehaul_transport_read(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_mode TEXT,p_input JSONB)
RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE routed BOOLEAN:=p_mode IN('LIST_ROUTING_2','DETAIL_ROUTING_2','COMMAND_ROUTING_2','REPLAY_ROUTING_2');BEGIN
 RETURN dispatch.linehaul_transport_read_versioned(p_actor,p_session,p_auth,p_environment,CASE WHEN routed THEN left(p_mode,length(p_mode)-10)ELSE p_mode END,p_input,routed);
END $$;
CREATE OR REPLACE FUNCTION dispatch.linehaul_transport_command(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_key UUID,p_request UUID,p_operation TEXT,p_input JSONB)
RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE routed BOOLEAN:=p_operation IN('DEPART_ROUTING_2','ARRIVE_ROUTING_2');BEGIN
 RETURN dispatch.linehaul_transport_command_versioned(p_actor,p_session,p_auth,p_environment,p_key,p_request,CASE WHEN routed THEN left(p_operation,length(p_operation)-10)ELSE p_operation END,p_input,routed);
END $$;
CREATE OR REPLACE FUNCTION dispatch.linehaul_complete_transport(p_receipt dispatch.station_command_receipt)
RETURNS VOID LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE schema_name TEXT:=p_receipt.result#>>'{workspace,schemaVersion}';BEGIN
 IF schema_name IS NULL OR schema_name NOT IN('LINEHAUL_TRANSPORT_1','LINEHAUL_TRANSPORT_ROUTING_2')THEN RAISE EXCEPTION 'TRANSPORT_RESULT_REQUIRED' USING ERRCODE='23514';END IF;
 PERFORM dispatch.linehaul_complete_transport_versioned(p_receipt,schema_name='LINEHAUL_TRANSPORT_ROUTING_2');
END $$;

REVOKE ALL ON FUNCTION dispatch.linehaul_transport_allowed_versioned(UUID,UUID,BIGINT,TEXT,UUID,BOOLEAN),
 dispatch.linehaul_transport_trip_versioned(UUID,UUID,BIGINT,TEXT,UUID,BOOLEAN),
 dispatch.linehaul_validate_transport_versioned(TEXT,JSONB,BOOLEAN),
 dispatch.linehaul_transport_workspace_versioned(UUID,BIGINT,BOOLEAN),
 dispatch.linehaul_transport_source_versioned(UUID,TEXT,BOOLEAN),
 dispatch.linehaul_transport_read_versioned(UUID,UUID,BIGINT,TEXT,TEXT,JSONB,BOOLEAN),
 dispatch.linehaul_transport_command_versioned(UUID,UUID,BIGINT,TEXT,UUID,UUID,TEXT,JSONB,BOOLEAN),
 dispatch.linehaul_complete_transport_versioned(dispatch.station_command_receipt,BOOLEAN) FROM PUBLIC,"${runtimeRole}";
