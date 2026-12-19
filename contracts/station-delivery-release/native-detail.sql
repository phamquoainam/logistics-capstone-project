-- Approved source/test assembly, after the closed command kernel, OUTSIDE Flyway.
-- This private query distinguishes pending Station custody from actual completed
-- movement. A receipt copy is never a replacement for these current checks.
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch'));END $$;
CREATE FUNCTION dispatch.station_release_read_snapshot(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_site UUID,p_side TEXT,p_assignment UUID)
RETURNS JSONB LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE workspace JSONB;admission JSONB;a dispatch.delivery_assignment;m dispatch.custody_movement;source dispatch.delivery_assignment_source;
 courier_truth JSONB;courier_grants JSONB;expected BIGINT;matched BIGINT;fingerprint TEXT;BEGIN
 admission:=dispatch.station_release_admit(p_actor,p_session,p_auth,p_environment,p_site,p_side);
 workspace:=dispatch.station_release_workspace(p_actor,p_session,p_auth,p_environment,p_site,p_side,p_assignment);
 IF workspace->'completed'='null'::JSONB THEN
  IF p_side='DELIVERY' THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
  RETURN dispatch.station_release_pending_snapshot(p_actor,p_session,p_auth,p_environment,p_site,p_side,p_assignment)||jsonb_build_object('workspace',workspace);
 END IF;
 SELECT * INTO a FROM dispatch.delivery_assignment WHERE id=p_assignment ORDER BY version DESC LIMIT 1;
 SELECT * INTO m FROM dispatch.custody_movement WHERE id=(workspace->'completed'->>'movementId')::UUID AND movement_kind='STATION_DELIVERY_RELEASE'
  AND delivery_assignment_id=a.id AND delivery_assignment_version=a.version AND origin_site_id=p_site AND driver_id=a.courier_id AND environment=p_environment;
 SELECT * INTO source FROM dispatch.delivery_assignment_source s WHERE s.environment=p_environment;
 IF source.reference IS NULL OR source.revision<>1 OR source.schema_version<>'DELIVERY_ASSIGNMENT_SOURCE_1'
  OR source.policy_reference<>'M4-CURRENT-DELIVERY-FACTS-20261206' OR source.policy_version<>'1' THEN
  RAISE EXCEPTION 'RELEASE_UNAVAILABLE' USING ERRCODE='23514';END IF;
 courier_truth:=identity.linehaul_driver_snapshot(a.courier_id,p_environment);
 SELECT jsonb_agg(jsonb_build_array(g.id,g.permission,g.version,g.effective_from,g.effective_to) ORDER BY g.permission,g.id)
 INTO courier_grants FROM dispatch.operational_site_assignment g WHERE g.account_id=a.courier_id AND g.site_id=p_site AND g.state='ACTIVE'
  AND g.permission IN('SITE_READ','DELIVERY_ASSIGNMENT_READ',CASE p_side WHEN 'DELIVERY' THEN 'DELIVERY_CONFIRM' ELSE 'DELIVERY_LOAD_CONFIRM' END) AND g.effective_from<=clock_timestamp() AND g.effective_to>clock_timestamp();
 IF courier_truth IS NULL OR jsonb_array_length(courier_grants) IS DISTINCT FROM 3 THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 SELECT count(*) INTO expected FROM dispatch.delivery_assignment_item i WHERE i.assignment_id=a.id AND i.assignment_version=a.version;
 SELECT count(*) INTO matched FROM dispatch.delivery_assignment_item i JOIN dispatch.custody_movement_item moved
  ON moved.movement_id=m.id AND moved.parcel_id=i.parcel_id AND moved.shipment_id=i.shipment_id AND moved.previous_version=i.custody_version AND moved.current_version=i.custody_version+1
  JOIN dispatch.pilot_custody held ON held.parcel_id=i.parcel_id AND held.shipment_id=i.shipment_id AND held.current_movement_id=m.id
   AND held.custody_version=moved.current_version AND held.current_holder_kind='COURIER' AND held.current_courier_id=a.courier_id AND held.current_site_code IS NULL
  WHERE i.assignment_id=a.id AND i.assignment_version=a.version;
 IF m.id IS NULL OR expected=0 OR matched<>expected OR(SELECT count(*) FROM dispatch.custody_movement_item i WHERE i.movement_id=m.id)<>expected THEN
  RAISE EXCEPTION 'PRECONDITION_STALE' USING ERRCODE='23514';END IF;
 IF NOT EXISTS(SELECT 1 FROM dispatch.delivery_release_confirmation o JOIN dispatch.delivery_release_confirmation c ON c.id=m.release_courier_confirmation_id
  JOIN dispatch.station_command_receipt r ON r.actor_id=o.actor_id AND r.site_id=o.site_id AND r.operation_key=o.operation_key
  JOIN dispatch.station_command_audit audit ON audit.id=r.audit_id
  WHERE o.id=m.release_ops_confirmation_id AND o.side='OPS' AND c.side='COURIER' AND o.actor_id<>c.actor_id AND c.actor_id=a.courier_id
   AND o.assignment_id=a.id AND c.assignment_id=a.id AND o.assignment_version=a.version AND c.assignment_version=a.version
   AND r.operation='RELEASE_OPS_CONFIRM' AND r.target_id=a.id AND r.result_version=a.version AND(r.facts->>'movementId')::UUID=m.id
   AND ROW(audit.actor_id,audit.site_id,audit.operation_key,audit.session_id,audit.security_version,audit.request_id,audit.operation,audit.target_id,audit.result_version,audit.input_digest,audit.occurred_at)
    IS NOT DISTINCT FROM ROW(r.actor_id,r.site_id,r.operation_key,r.session_id,r.security_version,r.request_id,r.operation,r.target_id,r.result_version,r.input_digest,r.created_at)) THEN
  RAISE EXCEPTION 'RELEASE_UNAVAILABLE' USING ERRCODE='23514';END IF;
 IF admission IS DISTINCT FROM dispatch.station_release_admit(p_actor,p_session,p_auth,p_environment,p_site,p_side)
  OR courier_truth IS DISTINCT FROM identity.linehaul_driver_snapshot(a.courier_id,p_environment)
  OR courier_grants IS DISTINCT FROM(SELECT jsonb_agg(jsonb_build_array(g.id,g.permission,g.version,g.effective_from,g.effective_to) ORDER BY g.permission,g.id)
   FROM dispatch.operational_site_assignment g WHERE g.account_id=a.courier_id AND g.site_id=p_site AND g.state='ACTIVE'
    AND g.permission IN('SITE_READ','DELIVERY_ASSIGNMENT_READ',CASE p_side WHEN 'DELIVERY' THEN 'DELIVERY_CONFIRM' ELSE 'DELIVERY_LOAD_CONFIRM' END) AND g.effective_from<=clock_timestamp() AND g.effective_to>clock_timestamp()) THEN
  RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 fingerprint:=encode(sha256(convert_to(jsonb_build_object('native',admission,'courierGrants',courier_grants,'courierTruth',courier_truth,
  'source',jsonb_build_object('reference',source.reference,'revision',source.revision),'movementId',m.id,'confirmedAt',m.occurred_at)::TEXT,'UTF8')),'hex');
 RETURN jsonb_build_object('load',workspace->'load','physical','[]'::JSONB,'authorityFingerprint',fingerprint,'workspace',workspace);
END $$;
REVOKE ALL ON FUNCTION dispatch.station_release_read_snapshot(UUID,UUID,BIGINT,TEXT,UUID,TEXT,UUID) FROM PUBLIC,"${runtimeRole}";
