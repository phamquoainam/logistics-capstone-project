-- Preserve the V79 fail-closed rule on reads that would expose an obsolete route.
-- Planning uses the existing Ops admission and exact outbound scope. A completed
-- or incoming reroute cannot prevent a Hub from planning its next leg.
-- The existing function signature, owner, EXECUTE grants and write paths are unchanged.
CREATE OR REPLACE FUNCTION dispatch.linehaul_trip_read(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_site UUID,p_operation TEXT,p_input JSONB)
RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;m dispatch.station_manifest;s dispatch.station_manifest_seal;old dispatch.station_command_receipt;
 row RECORD;size INTEGER;after_id UUID;total BIGINT:=0;seen INTEGER:=0;last_id UUID;next_id UUID;items JSONB:='[]'::JSONB;
 key UUID;op TEXT;command JSONB;h BYTEA;route JSONB;driver JSONB;source JSONB;BEGIN
 PERFORM dispatch.linehaul_require_ops(p_actor,p_session,p_auth,p_environment,p_site,
  CASE WHEN p_operation IN('REPLAY','COMMAND','DRIVERS') THEN 'TRANSFER_PREPARE' ELSE 'TRANSFER_READ' END);
 IF p_input IS NULL OR jsonb_typeof(p_input)<>'object' OR p_operation IS NULL OR p_operation NOT IN('LIST','DETAIL','ELIGIBLE','DRIVERS','COMMAND','REPLAY') THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 IF p_operation IN('COMMAND','REPLAY') THEN
  key:=(p_input->>'key')::UUID;IF key IS NULL OR key='00000000-0000-0000-0000-000000000000' THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  SELECT * INTO old FROM dispatch.station_command_receipt WHERE actor_id=p_actor AND site_id=p_site AND operation_key=key;
  IF p_operation='COMMAND' THEN
   IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input) k) IS DISTINCT FROM ARRAY['key']::TEXT[] THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
   IF old.operation NOT IN('TRIP_CREATE','TRIP_REASSIGN') OR old.operation IS NULL THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;RETURN old.result;
  END IF;
  IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input) k) IS DISTINCT FROM ARRAY['command','key','operation']::TEXT[] THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  op:=p_input->>'operation';command:=p_input->'command';PERFORM dispatch.linehaul_validate_command(op,command);
  h:=sha256(convert_to(jsonb_build_array('LINEHAUL_PLANNING_V1',p_actor,p_site,op,command)::TEXT,'UTF8'));
  IF old.operation_key IS NOT NULL THEN
   IF old.operation<>'TRIP_'||op OR old.input_digest<>h THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514';END IF;
   RETURN jsonb_build_object('result',jsonb_set(old.result,'{receipt,replayed}','true'::JSONB),'route',NULL);
  END IF;
  IF op='CREATE' THEN SELECT * INTO m FROM dispatch.station_manifest WHERE id=(command->>'manifestId')::UUID AND site_id=p_site;
  ELSE SELECT * INTO t FROM dispatch.linehaul_trip WHERE id=(command->>'tripId')::UUID AND origin_site_id=p_site;
   SELECT * INTO m FROM dispatch.station_manifest WHERE id=t.manifest_id AND site_id=p_site;END IF;
  IF m.id IS NULL THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
  RETURN jsonb_build_object('result',NULL,'route',m.route);
 END IF;
 IF p_operation='DETAIL' THEN
  IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input) k) IS DISTINCT FROM ARRAY['tripId']::TEXT[] THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  PERFORM dispatch.linehaul_reroute_legacy_guard(NULL,p_site,p_input,FALSE);
  SELECT * INTO t FROM dispatch.linehaul_trip WHERE id=(p_input->>'tripId')::UUID AND origin_site_id=p_site;
  IF t.id IS NULL THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
  PERFORM dispatch.linehaul_source(p_site,t.manifest_id,t.manifest_version,t.seal_id,p_environment,FALSE);
  RETURN dispatch.linehaul_trip_json(t.id,t.version);
 END IF;
 size:=(p_input->>'limit')::INTEGER;after_id:=(p_input->>'after')::UUID;
 IF size IS NULL OR size NOT BETWEEN 1 AND 50 OR after_id='00000000-0000-0000-0000-000000000000' THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 IF p_operation='LIST' THEN
  IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input) k) IS DISTINCT FROM ARRAY['after','code','driverId','limit']::TEXT[]
   OR length(coalesce(p_input->>'code',''))>80 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  FOR t IN SELECT lt.* FROM dispatch.linehaul_trip lt JOIN dispatch.linehaul_trip_assignment a ON a.id=lt.assignment_id
   WHERE lt.state='ASSIGNED' AND lt.origin_site_id=p_site AND(p_input->>'code' IS NULL OR strpos(lt.code,p_input->>'code')>0)
    AND(p_input->>'driverId' IS NULL OR a.driver_id=(p_input->>'driverId')::UUID) ORDER BY lt.id LOOP
   -- Validate every row in the requested planning scope before applying the cursor.
   -- Diverted inbound or completed Trips are outside this outbound ASSIGNED list.
   IF t.current_reroute_revision_id IS NOT NULL THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='23514';END IF;
   total:=total+1;
   IF after_id IS NULL OR t.id>after_id THEN seen:=seen+1;IF seen<=size THEN items:=items||jsonb_build_array(dispatch.linehaul_trip_summary(t.id,t.version));last_id:=t.id;ELSE next_id:=last_id;END IF;END IF;
  END LOOP;
  RETURN jsonb_build_object('siteId',p_site,'items',items,'total',total,'nextAfter',next_id,'canPrepare',dispatch.linehaul_ops_allowed(p_actor,p_site,p_environment,'TRANSFER_PREPARE'));
 ELSIF p_operation='ELIGIBLE' THEN
  IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input) k) IS DISTINCT FROM ARRAY['after','limit']::TEXT[] THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  -- An allocated Manifest is never eligible, including one attached to a rerouted Trip.
  FOR row IN SELECT sm.id,sm.version,sm.code,sm.route,ss.id seal_id,ss.sealed_at FROM dispatch.station_manifest sm JOIN dispatch.station_manifest_seal ss ON ss.manifest_id=sm.id
   WHERE sm.site_id=p_site AND sm.state='SEALED' AND NOT EXISTS(SELECT 1 FROM dispatch.linehaul_manifest_allocation a WHERE a.manifest_id=sm.id) ORDER BY sm.id LOOP
   IF NOT dispatch.linehaul_eligible_source(p_site,row.id,row.version,row.seal_id,p_environment) THEN CONTINUE;END IF;
   total:=total+1;IF after_id IS NULL OR row.id>after_id THEN seen:=seen+1;IF seen<=size THEN
    SELECT dispatch.station_manifest_items(sm.revision_id) INTO source FROM dispatch.station_manifest sm WHERE sm.id=row.id;
    items:=items||jsonb_build_array(jsonb_build_object('id',row.id,'code',row.code,'version',row.version,'route',row.route,
     'seal',jsonb_build_object('id',row.seal_id,'manifestVersion',row.version,'sealedAt',row.sealed_at),'itemCount',jsonb_array_length(source)));last_id:=row.id;ELSE next_id:=last_id;END IF;END IF;
  END LOOP;RETURN jsonb_build_object('siteId',p_site,'items',items,'total',total,'nextAfter',next_id);
 ELSE
  IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input) k) IS DISTINCT FROM ARRAY['after','limit','manifestId']::TEXT[] THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  SELECT * INTO m FROM dispatch.station_manifest WHERE id=(p_input->>'manifestId')::UUID AND site_id=p_site;
  -- Candidate evaluation still uses the sealed original route. Refuse it for this
  -- exact Manifest if its Trip has an approved reroute.
  IF EXISTS(SELECT 1 FROM dispatch.linehaul_trip lt
   WHERE lt.origin_site_id=p_site AND lt.manifest_id=m.id AND lt.current_reroute_revision_id IS NOT NULL)
  THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='23514';END IF;
  SELECT * INTO s FROM dispatch.station_manifest_seal WHERE manifest_id=m.id;
  PERFORM dispatch.linehaul_source(p_site,m.id,m.version,s.id,p_environment,TRUE);
  FOR row IN SELECT DISTINCT a.account_id FROM dispatch.operational_site_assignment a WHERE a.site_id=p_site AND a.permission='LINEHAUL_TRIP_READ' AND a.state='ACTIVE' ORDER BY a.account_id LOOP
   driver:=dispatch.linehaul_driver(row.account_id,p_environment,p_site,(m.route->>'destinationSiteId')::UUID);IF driver IS NULL THEN CONTINUE;END IF;
   total:=total+1;IF after_id IS NULL OR row.account_id>after_id THEN seen:=seen+1;IF seen<=size THEN
    items:=items||jsonb_build_array(jsonb_build_object('accountId',row.account_id,'displayName',driver->'principal'->>'displayName',
     'eligibilityRevision',encode(sha256(convert_to(driver::TEXT,'UTF8')),'hex')));last_id:=row.account_id;ELSE next_id:=last_id;END IF;END IF;
  END LOOP;RETURN jsonb_build_object('items',items,'total',total,'nextAfter',next_id);
 END IF;
END $$;
