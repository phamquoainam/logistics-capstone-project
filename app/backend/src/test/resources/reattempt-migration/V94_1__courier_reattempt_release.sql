-- Isolated TEST after V94. Replace only the existing V73 reader, preserving its ACL.
DO $owner$
DECLARE writer name;
BEGIN
 SELECT pg_get_userbyid(nspowner) INTO STRICT writer FROM pg_namespace WHERE nspname='dispatch';
 IF current_database() !~ '^argopost_admin_uat_[a-f0-9]{12}$'
  OR NOT EXISTS(SELECT FROM pg_roles r JOIN pg_proc p ON p.proowner=r.oid
   WHERE r.rolname=writer AND NOT r.rolcanlogin AND NOT r.rolsuper AND NOT r.rolcreaterole
    AND NOT r.rolcreatedb AND NOT r.rolreplication AND NOT r.rolbypassrls
    AND p.oid=to_regprocedure('dispatch.delivery_release_courier_read(uuid,uuid,bigint,text,text,jsonb)')
    AND p.prosecdef AND has_function_privilege('${runtimeRole}',p.oid,'EXECUTE'))
  OR pg_has_role('${runtimeRole}',writer,'MEMBER')
  OR to_regclass('dispatch.delivery_reattempt_link') IS NULL
 THEN RAISE EXCEPTION 'REATTEMPT_RELEASE_TEST_REQUIRED' USING ERRCODE='42501';END IF;
 EXECUTE format('SET LOCAL ROLE %I',writer);
END $owner$;

CREATE OR REPLACE FUNCTION dispatch.delivery_release_courier_read(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_mode TEXT,p_input JSONB)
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
  -- V94 serializes a successor on this parcel, not on the entire load.
  PERFORM pg_advisory_xact_lock_shared(hashtextextended('dispatch.delivery_assignment_revision/v1:'||parcel::text,0));
  DECLARE
   link dispatch.delivery_reattempt_link;
   latest dispatch.delivery_assignment_revision;
   member dispatch.delivery_assignment_item;
  BEGIN
   SELECT * INTO link FROM dispatch.delivery_reattempt_link l WHERE l.parcel_id=parcel;
   IF FOUND THEN
    IF p_environment<>'TEST' OR assignment<>link.assignment_id OR expected<>link.assignment_version
     OR expected<>1 OR shipment<>link.shipment_id OR EXISTS(SELECT FROM dispatch.delivery_reattempt_link l
      WHERE l.assignment_id=assignment AND l.xmin=pg_current_xact_id_if_assigned()::xid) THEN
     RAISE EXCEPTION 'PRECONDITION_STALE' USING ERRCODE='23514';END IF;
    SELECT * INTO latest FROM dispatch.delivery_assignment_revision r
     WHERE r.parcel_id=parcel ORDER BY revision DESC LIMIT 1;
    SELECT * INTO member FROM dispatch.delivery_assignment_item i
     WHERE i.assignment_id=assignment AND i.assignment_version=expected AND i.parcel_id=parcel;
    IF latest.observation IS DISTINCT FROM 'ACTIVE' OR latest.assignment_id IS DISTINCT FROM assignment
     OR latest.assignment_version IS DISTINCT FROM expected OR latest.shipment_id IS DISTINCT FROM shipment
     OR member.shipment_id IS DISTINCT FROM shipment OR member.custody_version IS DISTINCT FROM link.custody_version
     OR member.physical_source IS DISTINCT FROM jsonb_build_object('decisionId',link.decision_id,'movementId',link.movement_id)
     OR (SELECT count(*) FROM dispatch.delivery_assignment_item i WHERE i.assignment_id=assignment)<>1
     OR NOT EXISTS(SELECT FROM dispatch.custody_movement m
        JOIN dispatch.delivery_release_confirmation o ON o.id=m.release_ops_confirmation_id
        WHERE m.id=link.movement_id AND o.operation_key=link.release_operation_id AND o.side='OPS')
    THEN RAISE EXCEPTION 'PRECONDITION_STALE' USING ERRCODE='23514';END IF;

    -- V73 rechecks both confirmations, receipt/audit, native scope and actual
    -- Courier custody on the original movement. Orders owns V93 and terminal checks.
    released:=dispatch.station_release_read_snapshot(p_actor,p_session,p_auth,p_environment,site,'DELIVERY',link.original_id);
    IF released->'load'->'reference' IS DISTINCT FROM jsonb_build_object('assignmentId',link.original_id,'assignmentVersion',link.original_version)
     OR (released->'workspace'->'completed'->>'movementId')::uuid IS DISTINCT FROM link.movement_id
     OR NOT EXISTS(SELECT FROM jsonb_array_elements(released->'load'->'items') i
       WHERE i->'binding'=jsonb_build_object('parcelId',parcel,'shipmentId',shipment)
        AND (i->>'custodyVersion')::bigint+1=link.custody_version)
    THEN RAISE EXCEPTION 'PRECONDITION_STALE' USING ERRCODE='23514';END IF;
    RETURN jsonb_build_object('snapshot',jsonb_build_object(
     'reference',jsonb_build_object('assignmentId',assignment,'assignmentVersion',expected),
     'siteId',site,'courierId',p_actor,'movementId',link.movement_id,
     'releasedAt',released->'workspace'->'completed'->'confirmedAt',
     'items',jsonb_build_array(jsonb_build_object('binding',jsonb_build_object('parcelId',parcel,'shipmentId',shipment),
       'custodyVersion',member.custody_version))), 'authorityFingerprint',released->'authorityFingerprint');
   END IF;
  END;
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

RESET ROLE;
