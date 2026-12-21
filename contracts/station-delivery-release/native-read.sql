-- OPS09.b approved source/test LOCAL/TEST. Assembly OUTSIDE Flyway, after V72.
-- First TWO of exactly FOUR approved Runtime EXECUTEs. No write/custody action here.
DO $$ DECLARE owner_name NAME;BEGIN
 SELECT pg_get_userbyid(nspowner) INTO owner_name FROM pg_namespace WHERE nspname='dispatch';
 IF NOT EXISTS(SELECT 1 FROM pg_roles WHERE rolname=owner_name AND NOT rolcanlogin AND NOT rolsuper
  AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
  OR pg_has_role('${runtimeRole}',owner_name,'MEMBER') THEN RAISE EXCEPTION 'DISPATCH_NOLOGIN_OWNER_REQUIRED' USING ERRCODE='42501';END IF;
 EXECUTE format('SET LOCAL ROLE %I',owner_name);
END $$;

CREATE FUNCTION dispatch.station_release_admit(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_site UUID,p_side TEXT)
RETURNS JSONB LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE stamp TIMESTAMPTZ;site dispatch.carrier_site;sv dispatch.carrier_site_version;grants JSONB;action_permission TEXT;
BEGIN
 IF p_environment IS NULL OR p_environment NOT IN('LOCAL','TEST') OR p_side IS NULL OR p_side NOT IN('OPS','COURIER','DELIVERY')
  OR p_site IS NULL OR p_site='00000000-0000-0000-0000-000000000000'::UUID THEN
  RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 PERFORM pg_advisory_xact_lock(5279420865908921433);
 IF (p_side='OPS' AND NOT coalesce(identity.station_operations_session_bound(p_actor,p_session,p_auth,p_environment),FALSE))
  OR(p_side IN('COURIER','DELIVERY') AND NOT coalesce(identity.linehaul_courier_session_bound(p_actor,p_session,p_auth,p_environment),FALSE)) THEN
  RAISE EXCEPTION 'SESSION_INVALID' USING ERRCODE='42501';END IF;
 PERFORM pg_advisory_xact_lock_shared(730021,1);stamp:=clock_timestamp();
 SELECT * INTO site FROM dispatch.carrier_site s WHERE s.id=p_site;
 SELECT * INTO sv FROM dispatch.carrier_site_version v WHERE v.site_id=p_site AND v.effective_from<=stamp ORDER BY v.version DESC LIMIT 1;
 IF site.id IS NULL OR site.type<>'STATION' OR sv.id IS NULL OR sv.environment<>p_environment OR sv.state<>'ACTIVE'
  OR sv.effective_to<=stamp OR NOT('SITE_READ'=ANY(sv.capabilities) AND 'LINEHAUL_RECEIVING'=ANY(sv.capabilities)) THEN
  RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 action_permission:=CASE p_side WHEN 'OPS' THEN 'DELIVERY_RELEASE' WHEN 'DELIVERY' THEN 'DELIVERY_CONFIRM' ELSE 'DELIVERY_LOAD_CONFIRM' END;
 SELECT jsonb_agg(jsonb_build_array(a.id,a.permission,a.version,a.effective_from,a.effective_to) ORDER BY a.permission,a.id)
 INTO grants FROM dispatch.operational_site_assignment a WHERE a.account_id=p_actor AND a.site_id=p_site AND a.state='ACTIVE'
  AND a.permission IN('SITE_READ','DELIVERY_ASSIGNMENT_READ',action_permission) AND a.effective_from<=stamp AND a.effective_to>stamp;
 IF jsonb_array_length(grants) IS DISTINCT FROM 3 THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 RETURN jsonb_build_object('site',jsonb_build_object('id',site.id,'code',site.code,'type',site.type,'areaCode',sv.area_code,'version',sv.version),'grants',grants);
END $$;
REVOKE ALL ON FUNCTION dispatch.station_release_admit(UUID,UUID,BIGINT,TEXT,UUID,TEXT) FROM PUBLIC,"${runtimeRole}";

CREATE FUNCTION dispatch.station_release_pending_snapshot(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_site UUID,p_side TEXT,p_assignment UUID)
RETURNS JSONB LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE admission JSONB;again JSONB;header dispatch.delivery_assignment;item dispatch.delivery_assignment_item;
 held dispatch.pilot_custody;authority JSONB;courier_grants JSONB;courier_truth JSONB;source dispatch.delivery_assignment_source;
 items JSONB:='[]'::JSONB;pages JSONB:='[]'::JSONB;page JSONB;recorded JSONB;cases JSONB;stamp TIMESTAMPTZ;
BEGIN
 admission:=dispatch.station_release_admit(p_actor,p_session,p_auth,p_environment,p_site,p_side);
 IF p_assignment IS NULL OR p_assignment='00000000-0000-0000-0000-000000000000'::UUID THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 SELECT * INTO source FROM dispatch.delivery_assignment_source s WHERE s.environment=p_environment;
 IF source.reference IS NULL OR source.revision<>1 OR source.schema_version<>'DELIVERY_ASSIGNMENT_SOURCE_1'
  OR source.policy_reference<>'M4-CURRENT-DELIVERY-FACTS-20261206' OR source.policy_version<>'1' THEN
  RAISE EXCEPTION 'RELEASE_UNAVAILABLE' USING ERRCODE='23514';END IF;
 SELECT * INTO header FROM dispatch.delivery_assignment a WHERE a.id=p_assignment ORDER BY a.version DESC LIMIT 1;
 IF header.id IS NULL OR header.environment<>p_environment OR header.site_id<>p_site OR header.state<>'ASSIGNED'
  OR(p_side='COURIER' AND header.courier_id<>p_actor) THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 courier_truth:=identity.linehaul_driver_snapshot(header.courier_id,p_environment);stamp:=clock_timestamp();
 SELECT jsonb_agg(jsonb_build_array(a.id,a.permission,a.version,a.effective_from,a.effective_to) ORDER BY a.permission,a.id)
 INTO courier_grants FROM dispatch.operational_site_assignment a WHERE a.account_id=header.courier_id AND a.site_id=p_site
  AND a.state='ACTIVE' AND a.permission IN('SITE_READ','DELIVERY_ASSIGNMENT_READ','DELIVERY_LOAD_CONFIRM')
  AND a.effective_from<=stamp AND a.effective_to>stamp;
 IF courier_truth IS NULL OR jsonb_array_length(courier_grants) IS DISTINCT FROM 3 THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 -- Assignment physical_source was generated by the original immutable V70
 -- trigger. Recheck its exact current holder/version/movement before reusing
 -- those immutable historical path facts; never turn a copied page into authority.
 FOR item IN SELECT i.* FROM dispatch.delivery_assignment_item i WHERE i.assignment_id=header.id AND i.assignment_version=header.version ORDER BY i.parcel_id::TEXT LOOP
  SELECT * INTO held FROM dispatch.pilot_custody c WHERE c.parcel_id=item.parcel_id AND c.shipment_id=item.shipment_id;
  IF held.parcel_id IS NULL OR held.current_holder_kind<>'SITE' OR held.current_site_code IS DISTINCT FROM admission->'site'->>'code'
   OR held.custody_version IS DISTINCT FROM item.custody_version THEN RAISE EXCEPTION 'PRECONDITION_STALE' USING ERRCODE='23514';END IF;
  IF EXISTS(SELECT 1 FROM dispatch.station_parcel_allocation a WHERE a.parcel_id=item.parcel_id) THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
  page:=item.physical_source;recorded:=page->'items'->0;
  IF page->>'schemaVersion' IS DISTINCT FROM 'DESTINATION_DELIVERY_FACTS_1' OR jsonb_array_length(page->'items') IS DISTINCT FROM 1
   OR (recorded->>'parcelId')::UUID IS DISTINCT FROM item.parcel_id OR(recorded->>'shipmentId')::UUID IS DISTINCT FROM item.shipment_id
   OR(recorded->>'custodyVersion')::BIGINT IS DISTINCT FROM held.custody_version
   OR(recorded->>'currentMovementId')::UUID IS DISTINCT FROM held.current_movement_id
   OR recorded->'receiving' IS NULL OR recorded->'receiving'='null'::JSONB
   OR held.custody_version<3 OR held.custody_version%2<>1 THEN RAISE EXCEPTION 'RELEASE_UNAVAILABLE' USING ERRCODE='23514';END IF;
  SELECT coalesce(jsonb_agg(jsonb_build_object('id',d.id,'kind',d.kind,'recordedAt',d.recorded_at) ORDER BY d.id),'[]'::JSONB)
  INTO cases FROM dispatch.linehaul_receiving_discrepancy d WHERE d.environment=p_environment AND d.state='OPEN'
   AND d.held_parcel_ids @> ARRAY[item.parcel_id]::UUID[];
  page:=jsonb_set(jsonb_set(jsonb_set(jsonb_set(page,'{site}',admission->'site'),'{items,0,discrepancies}',cases),'{total}','1'::JSONB),'{nextAfter}','null'::JSONB);
  pages:=pages||jsonb_build_array(page);
  items:=items||jsonb_build_array(jsonb_build_object('binding',jsonb_build_object('parcelId',item.parcel_id,'shipmentId',item.shipment_id),'custodyVersion',item.custody_version));
 END LOOP;
 IF jsonb_array_length(items)=0 THEN RAISE EXCEPTION 'RELEASE_UNAVAILABLE' USING ERRCODE='23514';END IF;
 -- Repeat the assignee's native truth and finite grants at the end as well:
 -- wall-clock expiry can change while building a large complete load.
 IF courier_truth IS DISTINCT FROM identity.linehaul_driver_snapshot(header.courier_id,p_environment)
  OR courier_grants IS DISTINCT FROM(SELECT jsonb_agg(jsonb_build_array(a.id,a.permission,a.version,a.effective_from,a.effective_to) ORDER BY a.permission,a.id)
   FROM dispatch.operational_site_assignment a WHERE a.account_id=header.courier_id AND a.site_id=p_site
    AND a.state='ACTIVE' AND a.permission IN('SITE_READ','DELIVERY_ASSIGNMENT_READ','DELIVERY_LOAD_CONFIRM')
    AND a.effective_from<=clock_timestamp() AND a.effective_to>clock_timestamp()) THEN
  RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 again:=dispatch.station_release_admit(p_actor,p_session,p_auth,p_environment,p_site,p_side);
 IF admission IS DISTINCT FROM again OR header.version IS DISTINCT FROM(SELECT max(a.version) FROM dispatch.delivery_assignment a WHERE a.id=header.id)
  THEN RAISE EXCEPTION 'PRECONDITION_STALE' USING ERRCODE='23514';END IF;
 authority:=jsonb_build_object('native',admission,'courierGrants',courier_grants,'courierTruth',courier_truth,
  'source',jsonb_build_object('reference',source.reference,'revision',source.revision));
 RETURN jsonb_build_object('load',jsonb_build_object('reference',jsonb_build_object('assignmentId',header.id,'assignmentVersion',header.version),
  'siteId',header.site_id,'courierId',header.courier_id,'items',items),'physical',pages,
  'authorityFingerprint',encode(sha256(convert_to(authority::TEXT,'UTF8')),'hex'));
 -- Fingerprint detects a changed native/source snapshot; it is not a bearer
 -- capability. Raw credential/principal/grant metadata never leaves this function.
END $$;
REVOKE ALL ON FUNCTION dispatch.station_release_pending_snapshot(UUID,UUID,BIGINT,TEXT,UUID,TEXT,UUID) FROM PUBLIC,"${runtimeRole}";

CREATE FUNCTION dispatch.delivery_release_ops_read(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_site UUID,p_mode TEXT,p_input JSONB)
RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE key UUID;assignment UUID;receipt dispatch.station_command_receipt;
BEGIN
 PERFORM dispatch.station_release_admit(p_actor,p_session,p_auth,p_environment,p_site,'OPS');
 IF p_mode IS NULL OR p_mode NOT IN('DETAIL','COMMAND','REPLAY') OR jsonb_typeof(p_input) IS DISTINCT FROM 'object' OR pg_column_size(p_input)>65536 THEN
  RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 BEGIN
  IF p_mode='DETAIL' THEN
   IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input)k) IS DISTINCT FROM ARRAY['assignmentId']::TEXT[]
    OR jsonb_typeof(p_input->'assignmentId') IS DISTINCT FROM 'string' THEN RAISE EXCEPTION 'INVALID_INPUT';END IF;
   assignment:=(p_input->>'assignmentId')::UUID;
   IF assignment::TEXT IS DISTINCT FROM p_input->>'assignmentId' OR assignment='00000000-0000-0000-0000-000000000000'::UUID THEN RAISE EXCEPTION 'INVALID_INPUT';END IF;
  ELSE
   IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input)k) IS DISTINCT FROM
    (CASE p_mode WHEN 'COMMAND' THEN ARRAY['key']::TEXT[] ELSE ARRAY['command','key','operation']::TEXT[] END)
    OR jsonb_typeof(p_input->'key') IS DISTINCT FROM 'string' THEN RAISE EXCEPTION 'INVALID_INPUT';END IF;
   key:=(p_input->>'key')::UUID;
   IF key::TEXT IS DISTINCT FROM p_input->>'key' OR key='00000000-0000-0000-0000-000000000000'::UUID THEN RAISE EXCEPTION 'INVALID_INPUT';END IF;
   IF p_mode='REPLAY' AND(jsonb_typeof(p_input->'command') IS DISTINCT FROM 'object' OR p_input->>'operation' IS NULL
    OR p_input->>'operation' NOT IN('SCAN','CONFIRM')) THEN RAISE EXCEPTION 'INVALID_INPUT';END IF;
  END IF;
 EXCEPTION WHEN OTHERS THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END;
 IF p_mode='DETAIL' THEN RETURN dispatch.station_release_read_snapshot(p_actor,p_session,p_auth,p_environment,p_site,'OPS',assignment);END IF;
 SELECT * INTO receipt FROM dispatch.station_command_receipt r WHERE r.actor_id=p_actor AND r.site_id=p_site AND r.operation_key=key;
 IF receipt.operation_key IS NULL THEN
  IF p_mode='REPLAY' THEN RETURN jsonb_build_object('result',NULL);END IF;
  RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 IF receipt.environment<>p_environment OR receipt.operation NOT IN('RELEASE_OPS_SCAN','RELEASE_OPS_CONFIRM')
  OR(p_mode='REPLAY' AND(receipt.operation<>'RELEASE_OPS_'||(p_input->>'operation') OR receipt.facts->'command' IS DISTINCT FROM p_input->'command')) THEN
  RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514';END IF;
 RETURN jsonb_build_object('result',jsonb_set(receipt.result,'{receipt,replayed}','true'::JSONB));
END $$;
REVOKE ALL ON FUNCTION dispatch.delivery_release_ops_read(UUID,UUID,BIGINT,TEXT,UUID,TEXT,JSONB) FROM PUBLIC,"${runtimeRole}";
GRANT EXECUTE ON FUNCTION dispatch.delivery_release_ops_read(UUID,UUID,BIGINT,TEXT,UUID,TEXT,JSONB) TO "${runtimeRole}";

-- Own-Courier only: discover the Site from the real current assignment or own
-- committed original-key receipt after native authentication, never user input.
CREATE FUNCTION dispatch.delivery_release_courier_read(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_mode TEXT,p_input JSONB)
RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE key UUID;assignment UUID;site UUID;receipt dispatch.station_command_receipt;released JSONB;expected BIGINT;parcel UUID;shipment UUID;
BEGIN
 PERFORM pg_advisory_xact_lock(5279420865908921433);
 IF p_environment IS NULL OR p_environment NOT IN('LOCAL','TEST')
  OR NOT coalesce(identity.linehaul_courier_session_bound(p_actor,p_session,p_auth,p_environment),FALSE) THEN
  RAISE EXCEPTION 'SESSION_INVALID' USING ERRCODE='42501';END IF;
 IF p_mode IS NULL OR p_mode NOT IN('DETAIL','COMMAND','REPLAY','RELEASED') OR jsonb_typeof(p_input) IS DISTINCT FROM 'object' OR pg_column_size(p_input)>65536 THEN
  RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 BEGIN
  IF p_mode='RELEASED' THEN
   IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input)k) IS DISTINCT FROM ARRAY['assignmentId','assignmentVersion','parcelId','shipmentId']::TEXT[]
    OR jsonb_typeof(p_input->'assignmentId') IS DISTINCT FROM 'string' OR jsonb_typeof(p_input->'assignmentVersion') IS DISTINCT FROM 'number'
    OR jsonb_typeof(p_input->'parcelId') IS DISTINCT FROM 'string' OR jsonb_typeof(p_input->'shipmentId') IS DISTINCT FROM 'string'
    OR p_input->>'assignmentVersion' !~ '^[1-9][0-9]{0,15}$' THEN RAISE EXCEPTION 'INVALID_INPUT';END IF;
   assignment:=(p_input->>'assignmentId')::UUID;expected:=(p_input->>'assignmentVersion')::BIGINT;
   parcel:=(p_input->>'parcelId')::UUID;shipment:=(p_input->>'shipmentId')::UUID;
   IF expected NOT BETWEEN 1 AND 9007199254740991 OR assignment::TEXT IS DISTINCT FROM p_input->>'assignmentId'
    OR parcel::TEXT IS DISTINCT FROM p_input->>'parcelId' OR shipment::TEXT IS DISTINCT FROM p_input->>'shipmentId'
    OR '00000000-0000-0000-0000-000000000000'::UUID IN(assignment,parcel,shipment) THEN RAISE EXCEPTION 'INVALID_INPUT';END IF;
  ELSIF p_mode='DETAIL' THEN
   IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input)k) IS DISTINCT FROM ARRAY['assignmentId']::TEXT[]
    OR jsonb_typeof(p_input->'assignmentId') IS DISTINCT FROM 'string' THEN RAISE EXCEPTION 'INVALID_INPUT';END IF;
   assignment:=(p_input->>'assignmentId')::UUID;
   IF assignment::TEXT IS DISTINCT FROM p_input->>'assignmentId' OR assignment='00000000-0000-0000-0000-000000000000'::UUID THEN RAISE EXCEPTION 'INVALID_INPUT';END IF;
  ELSE
   IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input)k) IS DISTINCT FROM
    (CASE p_mode WHEN 'COMMAND' THEN ARRAY['key']::TEXT[] ELSE ARRAY['command','key','operation']::TEXT[] END)
    OR jsonb_typeof(p_input->'key') IS DISTINCT FROM 'string' THEN RAISE EXCEPTION 'INVALID_INPUT';END IF;
   key:=(p_input->>'key')::UUID;
   IF key::TEXT IS DISTINCT FROM p_input->>'key' OR key='00000000-0000-0000-0000-000000000000'::UUID THEN RAISE EXCEPTION 'INVALID_INPUT';END IF;
   IF p_mode='REPLAY' AND(jsonb_typeof(p_input->'command') IS DISTINCT FROM 'object' OR p_input->>'operation' IS NULL
    OR p_input->>'operation' NOT IN('SCAN','CONFIRM')) THEN RAISE EXCEPTION 'INVALID_INPUT';END IF;
  END IF;
 EXCEPTION WHEN OTHERS THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END;
 IF p_mode='RELEASED' THEN
  -- Authenticate before resolving private assignment existence. Site comes from
  -- latest native-owned assignment, never from the request or old receipt.
  SELECT a.site_id INTO site FROM dispatch.delivery_assignment a WHERE a.id=assignment AND a.environment=p_environment
   AND a.courier_id=p_actor AND a.state='ASSIGNED' AND a.version=(SELECT max(v.version) FROM dispatch.delivery_assignment v WHERE v.id=a.id);
  IF site IS NULL THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
  released:=dispatch.station_release_read_snapshot(p_actor,p_session,p_auth,p_environment,site,'DELIVERY',assignment);
  IF (released->'load'->'reference'->>'assignmentVersion')::BIGINT<>expected THEN RAISE EXCEPTION 'PRECONDITION_STALE' USING ERRCODE='23514';END IF;
  IF NOT EXISTS(SELECT 1 FROM jsonb_array_elements(released->'load'->'items')i
   WHERE (i->'binding'->>'parcelId')::UUID=parcel AND(i->'binding'->>'shipmentId')::UUID=shipment) THEN
   RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
  RETURN jsonb_build_object('snapshot',jsonb_build_object('reference',released->'load'->'reference',
   'siteId',site,'courierId',p_actor,'movementId',released->'workspace'->'completed'->'movementId',
   'releasedAt',released->'workspace'->'completed'->'confirmedAt','items',
   (SELECT jsonb_agg(jsonb_set(i,'{custodyVersion}',to_jsonb((i->>'custodyVersion')::BIGINT+1)) ORDER BY i->'binding'->>'parcelId')
    FROM jsonb_array_elements(released->'load'->'items')i)), 'authorityFingerprint',released->'authorityFingerprint');
 END IF;
 IF p_mode='DETAIL' THEN
  SELECT a.site_id INTO site FROM dispatch.delivery_assignment a WHERE a.id=assignment AND a.environment=p_environment
   AND a.courier_id=p_actor AND a.state='ASSIGNED' AND a.version=(SELECT max(current_row.version) FROM dispatch.delivery_assignment current_row WHERE current_row.id=a.id);
  IF site IS NULL THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
  RETURN dispatch.station_release_read_snapshot(p_actor,p_session,p_auth,p_environment,site,'COURIER',assignment);
 END IF;
 SELECT * INTO receipt FROM dispatch.station_command_receipt r WHERE r.actor_id=p_actor AND r.operation_key=key
  AND r.environment=p_environment AND r.operation IN('RELEASE_COURIER_SCAN','RELEASE_COURIER_CONFIRM');
 IF receipt.operation_key IS NULL THEN
  IF p_mode='REPLAY' THEN RETURN jsonb_build_object('result',NULL);END IF;
  RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 PERFORM dispatch.station_release_admit(p_actor,p_session,p_auth,p_environment,receipt.site_id,'COURIER');
 IF p_mode='REPLAY' AND(receipt.operation<>'RELEASE_COURIER_'||(p_input->>'operation') OR receipt.facts->'command' IS DISTINCT FROM p_input->'command') THEN
  RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514';END IF;
 RETURN jsonb_build_object('result',jsonb_set(receipt.result,'{receipt,replayed}','true'::JSONB));
END $$;
REVOKE ALL ON FUNCTION dispatch.delivery_release_courier_read(UUID,UUID,BIGINT,TEXT,TEXT,JSONB) FROM PUBLIC,"${runtimeRole}";
GRANT EXECUTE ON FUNCTION dispatch.delivery_release_courier_read(UUID,UUID,BIGINT,TEXT,TEXT,JSONB) TO "${runtimeRole}";
