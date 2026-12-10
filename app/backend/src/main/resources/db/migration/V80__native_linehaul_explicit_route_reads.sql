-- V80: accepted actual-reroute native route projection. SOURCE/TEST only.
-- Replace the existing six-argument reader in place. No new function, grant,
-- table, policy activation, account, purpose, membership or custody mutation.
DO $$ DECLARE owner_name NAME;f RECORD;BEGIN
 SELECT pg_get_userbyid(nspowner) INTO owner_name FROM pg_namespace WHERE nspname='dispatch';
 SELECT p.* INTO f FROM pg_proc p WHERE p.oid='dispatch.courier_linehaul_trip_read(uuid,uuid,bigint,text,text,jsonb)'::regprocedure;
 IF NOT EXISTS(SELECT 1 FROM pg_roles WHERE rolname=owner_name AND NOT rolcanlogin AND NOT rolsuper
   AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
  OR pg_has_role('${runtimeRole}',owner_name,'MEMBER') OR f.proowner<>(SELECT nspowner FROM pg_namespace WHERE nspname='dispatch')
  OR NOT f.prosecdef OR f.proconfig IS DISTINCT FROM ARRAY['search_path=pg_catalog']::TEXT[]
  OR NOT has_function_privilege('${runtimeRole}',f.oid,'EXECUTE')
  OR EXISTS(SELECT 1 FROM aclexplode(coalesce(f.proacl,acldefault('f',f.proowner)))a WHERE a.grantee=0 AND a.privilege_type='EXECUTE')
 THEN RAISE EXCEPTION 'LINEHAUL_NOLOGIN_OWNER_REQUIRED' USING ERRCODE='42501';END IF;
END $$;
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch'));END $$;

CREATE OR REPLACE FUNCTION dispatch.courier_linehaul_trip_read(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_operation TEXT,p_input JSONB)
RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;size INTEGER;after_id UUID;total BIGINT:=0;seen INTEGER:=0;last_id UUID;next_id UUID;items JSONB:='[]'::JSONB;effective JSONB;trip_json JSONB;summary JSONB;expected UUID[];received UUID[];held UUID[];destination UUID;found_trip BOOLEAN:=FALSE;BEGIN
 PERFORM pg_advisory_xact_lock(5279420865908921433);
 IF NOT identity.linehaul_courier_session_bound(p_actor,p_session,p_auth,p_environment) THEN RAISE EXCEPTION 'SESSION_INVALID' USING ERRCODE='42501';END IF;
 PERFORM pg_advisory_xact_lock(730021,1);

 -- Explicit versioned modes reuse this exact closed Runtime function. No routing
 -- data grants permission and no expired approval policy erases retained facts.
 IF p_operation IN('LIST_ROUTING_2','DETAIL_ROUTING_2') THEN
  IF p_environment IS NULL OR p_environment NOT IN('LOCAL','TEST')
   OR current_setting('transaction_isolation')<>'read committed' OR current_setting('transaction_read_only')<>'off'
   OR jsonb_typeof(p_input) IS DISTINCT FROM 'object'
  THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='23514';END IF;
  IF p_operation='DETAIL_ROUTING_2' THEN
   IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input)k) IS DISTINCT FROM ARRAY['tripId']::TEXT[]
    OR jsonb_typeof(p_input->'tripId') IS DISTINCT FROM 'string'
    OR p_input->>'tripId' !~ '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'
    OR p_input->>'tripId'='00000000-0000-0000-0000-000000000000'
   THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  ELSE
   IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input)k) IS DISTINCT FROM ARRAY['after','limit']::TEXT[]
    OR jsonb_typeof(p_input->'limit') IS DISTINCT FROM 'number' OR p_input->>'limit' !~ '^[1-9][0-9]?$'
    OR(p_input->>'limit')::INTEGER NOT BETWEEN 1 AND 50
    OR(jsonb_typeof(p_input->'after') IS DISTINCT FROM 'null' AND(jsonb_typeof(p_input->'after') IS DISTINCT FROM 'string'
     OR p_input->>'after' !~ '^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$'
     OR p_input->>'after'='00000000-0000-0000-0000-000000000000'))
   THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
   size:=(p_input->>'limit')::INTEGER;after_id:=(p_input->>'after')::UUID;
   IF(SELECT count(DISTINCT g.site_id) FROM dispatch.operational_site_assignment g
    JOIN dispatch.carrier_site_version v ON v.site_id=g.site_id
    WHERE g.account_id=p_actor AND g.permission='LINEHAUL_TRIP_READ' AND g.state='ACTIVE'
     AND g.effective_from<=clock_timestamp() AND g.effective_to>clock_timestamp()
     AND v.environment=p_environment AND v.state='ACTIVE' AND 'SITE_READ'=ANY(v.capabilities)
     AND v.effective_from<=clock_timestamp() AND(v.effective_to IS NULL OR v.effective_to>clock_timestamp())
     AND v.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x WHERE x.site_id=v.site_id AND x.effective_from<=clock_timestamp())
     AND EXISTS(SELECT 1 FROM dispatch.operational_site_assignment b WHERE b.account_id=p_actor AND b.site_id=g.site_id
      AND b.permission='SITE_READ' AND b.state='ACTIVE' AND b.effective_from<=clock_timestamp() AND b.effective_to>clock_timestamp()))<2
   THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
  END IF;
  FOR t IN SELECT lt.* FROM dispatch.linehaul_trip lt JOIN dispatch.linehaul_trip_assignment a ON a.id=lt.assignment_id AND a.trip_id=lt.id
   WHERE a.driver_id=p_actor AND((p_operation='DETAIL_ROUTING_2' AND lt.id=(p_input->>'tripId')::UUID)
    OR(p_operation='LIST_ROUTING_2' AND lt.state='ASSIGNED')) ORDER BY lt.id LOOP
   found_trip:=TRUE;
   IF NOT EXISTS(SELECT 1 FROM dispatch.linehaul_trip_revision r WHERE r.trip_id=t.id AND r.version=t.version
     AND r.assignment_id=t.assignment_id AND r.reroute_revision_id IS NOT DISTINCT FROM t.current_reroute_revision_id)
    OR t.current_reroute_revision_id IS DISTINCT FROM dispatch.linehaul_reroute_at_version(t.id,t.version)
    OR t.state IS DISTINCT FROM dispatch.linehaul_lifecycle_state(t.id,t.version)
   THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='23514';END IF;
   PERFORM dispatch.linehaul_handover_manifest(t.id);
   effective:=dispatch.linehaul_reroute_effective_json(t.id,t.version);
   destination:=(effective->'effectiveLeg'->>'destinationSiteId')::UUID;
   IF destination IS NULL THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='23514';END IF;
   IF dispatch.linehaul_driver(p_actor,p_environment,t.origin_site_id,destination) IS NULL
   THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
   IF t.current_reroute_revision_id IS NOT NULL AND NOT EXISTS(
    SELECT 1 FROM dispatch.linehaul_reroute_revision r WHERE r.id=t.current_reroute_revision_id AND r.trip_id=t.id
     AND r.assignment_id=t.assignment_id AND r.manifest_id=t.manifest_id AND r.manifest_version=t.manifest_version
     AND r.seal_id=t.seal_id AND r.origin_site_id=t.origin_site_id AND r.destination_site_id=destination AND r.environment=p_environment)
   THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='23514';END IF;
   SELECT array_agg(i.parcel_id ORDER BY i.parcel_id) INTO expected FROM dispatch.station_manifest m
    JOIN dispatch.station_manifest_item i ON i.revision_id=m.revision_id WHERE m.id=t.manifest_id;
   IF cardinality(expected) NOT BETWEEN 1 AND 200 THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='23514';END IF;
   IF t.state='ASSIGNED' THEN
    -- Before physical handover the source must still be held at the real origin.
    PERFORM dispatch.linehaul_source(t.origin_site_id,t.manifest_id,t.manifest_version,t.seal_id,p_environment,FALSE);
   ELSE
    -- Expected membership is not held custody. Use the existing authoritative
    -- remaining-holder reader; accepted receipts explain only their received set.
    held:=dispatch.linehaul_transport_held(t.id);
    SELECT coalesce(array_agg(i.parcel_id ORDER BY i.parcel_id),'{}'::UUID[]) INTO received
     FROM dispatch.linehaul_receiving_item i JOIN dispatch.linehaul_receiving_receipt r ON r.id=i.receipt_id
     WHERE i.trip_id=t.id AND r.trip_id=t.id AND r.trip_version<=t.version;
    IF(t.state='RECEIVED' AND received IS DISTINCT FROM expected)
     OR(t.state<>'RECEIVED' AND (SELECT array_agg(id ORDER BY id) FROM unnest(held||received)x(id)) IS DISTINCT FROM expected)
    THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='23514';END IF;
   END IF;
   trip_json:=dispatch.linehaul_reroute_original_trip_json(t.id,t.version);
   IF trip_json IS NULL OR jsonb_array_length(trip_json->'items') IS DISTINCT FROM cardinality(expected)
   THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='23514';END IF;
   IF p_operation='DETAIL_ROUTING_2' THEN
    RETURN jsonb_build_object('schemaVersion','LINEHAUL_TRIP_ROUTING_2','trip',trip_json,'effectiveRoute',effective);
   END IF;
   -- Validate every owned candidate before applying cursor/limit. Denial or an
   -- unavailable route beyond a page must never turn into a checked empty page.
   total:=total+1;IF after_id IS NULL OR t.id>after_id THEN seen:=seen+1;IF seen<=size THEN
    summary:=(trip_json-ARRAY['items','seal','provenance'])||jsonb_build_object('sealId',trip_json->'seal'->'id','itemCount',cardinality(expected));
    items:=items||jsonb_build_array(jsonb_build_object('trip',summary,'effectiveRoute',effective));last_id:=t.id;
    ELSE next_id:=last_id;END IF;END IF;
  END LOOP;
  IF p_operation='DETAIL_ROUTING_2' THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
  RETURN jsonb_build_object('schemaVersion','LINEHAUL_TRIP_PAGE_ROUTING_2','items',items,'total',total,'nextAfter',next_id);
 END IF;
 PERFORM dispatch.linehaul_reroute_legacy_guard(p_actor,NULL,p_input,TRUE);
 IF p_operation IS NULL OR p_operation NOT IN('LIST','DETAIL') OR p_input IS NULL OR jsonb_typeof(p_input)<>'object' THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 IF p_operation='DETAIL' THEN
  IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input) k) IS DISTINCT FROM ARRAY['tripId']::TEXT[] THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  SELECT lt.* INTO t FROM dispatch.linehaul_trip lt JOIN dispatch.linehaul_trip_assignment a ON a.id=lt.assignment_id WHERE lt.id=(p_input->>'tripId')::UUID AND a.driver_id=p_actor;
  IF t.id IS NULL THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
  IF dispatch.linehaul_driver(p_actor,p_environment,t.origin_site_id,t.destination_site_id) IS NULL THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
  PERFORM dispatch.linehaul_source(t.origin_site_id,t.manifest_id,t.manifest_version,t.seal_id,p_environment,FALSE);
  RETURN dispatch.linehaul_trip_json(t.id,t.version);
 END IF;
 IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input) k) IS DISTINCT FROM ARRAY['after','limit']::TEXT[] THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 size:=(p_input->>'limit')::INTEGER;after_id:=(p_input->>'after')::UUID;
 IF size IS NULL OR size NOT BETWEEN 1 AND 50 OR after_id='00000000-0000-0000-0000-000000000000' THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 IF(SELECT count(DISTINCT a.site_id) FROM dispatch.operational_site_assignment a WHERE a.account_id=p_actor AND a.permission='LINEHAUL_TRIP_READ' AND a.state='ACTIVE' AND a.effective_from<=clock_timestamp() AND a.effective_to>clock_timestamp()
  AND EXISTS(SELECT 1 FROM dispatch.operational_site_assignment b WHERE b.account_id=p_actor AND b.site_id=a.site_id AND b.permission='SITE_READ' AND b.state='ACTIVE' AND b.effective_from<=clock_timestamp() AND b.effective_to>clock_timestamp()))<2 THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 FOR t IN SELECT lt.* FROM dispatch.linehaul_trip lt JOIN dispatch.linehaul_trip_assignment a ON a.id=lt.assignment_id WHERE a.driver_id=p_actor AND lt.state='ASSIGNED' ORDER BY lt.id LOOP
  IF dispatch.linehaul_driver(p_actor,p_environment,t.origin_site_id,t.destination_site_id) IS NULL THEN CONTINUE;END IF;
  total:=total+1;IF after_id IS NULL OR t.id>after_id THEN seen:=seen+1;IF seen<=size THEN items:=items||jsonb_build_array(dispatch.linehaul_trip_summary(t.id,t.version));last_id:=t.id;ELSE next_id:=last_id;END IF;END IF;
 END LOOP;RETURN jsonb_build_object('items',items,'total',total,'nextAfter',next_id);
END $$;
