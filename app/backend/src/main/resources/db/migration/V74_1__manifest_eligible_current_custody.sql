-- Forward 74.1: current custody bounds Manifest eligibility before count/keyset/limit.
-- Replaces one existing reader only. Original V1-V74, function OID/owner/ACL,
-- security-definer/search_path and all auth/currentness/write guards are retained.
-- No table, role, membership, permission, Runtime EXECUTE or business mutation.
-- Standard fractional Flyway version follows V74 without requiring independent V75.
DO $$ BEGIN
 IF to_regprocedure('dispatch.station_manifest_read(uuid,uuid,bigint,text,uuid,text,jsonb)') IS NULL
  OR NOT EXISTS(SELECT 1 FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace
   WHERE p.oid='dispatch.station_manifest_read(uuid,uuid,bigint,text,uuid,text,jsonb)'::regprocedure
    AND p.proowner=n.nspowner AND p.prosecdef AND 'search_path=pg_catalog'=ANY(p.proconfig))
 THEN RAISE EXCEPTION 'MANIFEST_CURRENT_CUSTODY_PREREQUISITE_REQUIRED' USING ERRCODE='42501';END IF;
 EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch'));
END $$;

CREATE OR REPLACE FUNCTION dispatch.station_manifest_read(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_site UUID,p_operation TEXT,p_input JSONB)
RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
<<manifest_read>>
DECLARE receipt dispatch.station_command_receipt;m dispatch.station_manifest;row RECORD;route JSONB;items JSONB:='[]'::JSONB;
 ref JSONB;after_id UUID;last_id UUID;next_id UUID;parcel UUID;editable UUID;size INTEGER;seen INTEGER:=0;total BIGINT;h BYTEA;op TEXT;BEGIN
 op:=p_input->>'operation';
 PERFORM dispatch.station_require_authority(p_actor,p_session,p_auth,p_environment,p_site,
  CASE WHEN p_operation IN('REPLAY','ROUTE') AND op IN('CREATE','REPLACE') THEN 'STATION_MANIFEST_WRITE'
       WHEN p_operation IN('REPLAY','ROUTE') AND op='SEAL' THEN 'STATION_MANIFEST_SEAL' ELSE 'STATION_MANIFEST_READ' END);
 IF p_input IS NULL OR jsonb_typeof(p_input)<>'object' OR p_operation IS NULL OR p_operation NOT IN('LIST','DETAIL','ROUTES','ROUTE','ELIGIBLE','COMMAND','REPLAY') THEN
  RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 IF p_operation='ROUTE' THEN
  IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input) k) IS DISTINCT FROM ARRAY['operation','route']::TEXT[] OR op IS NULL OR op NOT IN('READ','CREATE','REPLACE','SEAL') THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  RETURN dispatch.station_manifest_route(p_site,p_environment,p_input->'route');
 END IF;
 IF p_operation IN('COMMAND','REPLAY') THEN
  IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input) k) IS DISTINCT FROM
   (CASE WHEN p_operation='COMMAND' THEN ARRAY['key'] ELSE ARRAY['command','key','operation'] END)::TEXT[] OR
   (p_operation='REPLAY' AND(op IS NULL OR op NOT IN('CREATE','REPLACE','SEAL'))) THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  SELECT * INTO receipt FROM dispatch.station_command_receipt WHERE actor_id=p_actor AND site_id=p_site AND operation_key=(p_input->>'key')::UUID;
  IF NOT FOUND THEN IF p_operation='REPLAY' THEN RETURN NULL;END IF;RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
  IF receipt.operation NOT IN('MANIFEST_CREATE','MANIFEST_REPLACE','MANIFEST_SEAL') THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514';END IF;
  IF p_operation='REPLAY' THEN
   h:=sha256(convert_to(jsonb_build_array('STATION_MANIFEST_V1',p_actor,p_site,op,p_input->'command')::TEXT,'UTF8'));
   IF receipt.operation<>'MANIFEST_'||op OR receipt.input_digest<>h THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514';END IF;
  END IF;RETURN jsonb_set(receipt.result,'{receipt,replayed}','true'::JSONB);
 END IF;
 IF p_operation='DETAIL' THEN
  IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input) k) IS DISTINCT FROM ARRAY['manifestId']::TEXT[] THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  SELECT * INTO m FROM dispatch.station_manifest WHERE id=(p_input->>'manifestId')::UUID AND site_id=p_site;
  IF NOT FOUND THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
  RETURN jsonb_build_object('manifest',dispatch.station_manifest_json(m.id,m.revision_id),
   'canWrite',EXISTS(SELECT 1 FROM dispatch.operational_site_assignment a WHERE a.account_id=p_actor AND a.site_id=p_site AND a.permission='STATION_MANIFEST_WRITE' AND a.state='ACTIVE' AND a.effective_from<=clock_timestamp() AND a.effective_to>clock_timestamp()),
   'canSeal',EXISTS(SELECT 1 FROM dispatch.operational_site_assignment a WHERE a.account_id=p_actor AND a.site_id=p_site AND a.permission='STATION_MANIFEST_SEAL' AND a.state='ACTIVE' AND a.effective_from<=clock_timestamp() AND a.effective_to>clock_timestamp()));
 END IF;
 after_id:=(p_input->>'after')::UUID;size:=(p_input->>'limit')::INTEGER;
 IF size IS NULL OR size NOT BETWEEN 1 AND 50 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 IF p_operation='ROUTES' THEN
  IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input) k) IS DISTINCT FROM ARRAY['after','limit']::TEXT[] THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  FOR row IN SELECT DISTINCT ON(l.link_id) l.link_id,l.version,l.to_site_id,
   (SELECT max(o.version) FROM dispatch.carrier_site_version o WHERE o.site_id=p_site AND o.effective_from<=clock_timestamp()) AS origin_version,
   (SELECT max(d.version) FROM dispatch.carrier_site_version d WHERE d.site_id=l.to_site_id AND d.effective_from<=clock_timestamp()) AS destination_version
   FROM dispatch.carrier_site_link l WHERE l.from_site_id=p_site AND l.effective_from<=clock_timestamp()
    AND(after_id IS NULL OR l.link_id>after_id) ORDER BY l.link_id,l.version DESC LOOP
   ref:=jsonb_build_object('destinationSiteId',row.to_site_id,'destinationSiteVersion',row.destination_version,'originSiteVersion',row.origin_version,'linkId',row.link_id,'linkVersion',row.version);
   BEGIN route:=dispatch.station_manifest_route(p_site,p_environment,ref);
   EXCEPTION WHEN check_violation THEN IF SQLERRM='ROUTE_STALE' THEN CONTINUE;ELSE RAISE;END IF;END;
   seen:=seen+1;IF seen>size THEN next_id:=last_id;EXIT;END IF;items:=items||jsonb_build_array(route);last_id:=row.link_id;
  END LOOP;RETURN jsonb_build_object('items',items,'nextAfter',next_id);
 END IF;
 IF p_operation='ELIGIBLE' THEN
  IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input) k) IS DISTINCT FROM ARRAY['after','editableManifestId','limit','parcelId','route']::TEXT[] THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  route:=dispatch.station_manifest_route(p_site,p_environment,p_input->'route');editable:=(p_input->>'editableManifestId')::UUID;parcel:=(p_input->>'parcelId')::UUID;
  IF editable IS NOT NULL AND NOT EXISTS(SELECT 1 FROM dispatch.station_manifest x WHERE x.id=editable AND x.site_id=p_site AND x.state='DRAFT' AND dispatch.station_manifest_same_route(x.route,manifest_read.route)) THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
  SELECT count(*) INTO total FROM dispatch.station_sort_current c JOIN dispatch.station_sort_decision d ON d.id=c.decision_id
   LEFT JOIN dispatch.station_parcel_allocation a ON a.parcel_id=c.parcel_id
   WHERE d.site_id=p_site AND EXISTS(SELECT 1 FROM dispatch.pilot_custody held
      JOIN dispatch.pilot_intake_acceptance intake ON intake.id=held.acceptance_id AND intake.shipment_id=held.shipment_id
      JOIN dispatch.carrier_site current_site ON current_site.id=p_site AND current_site.code=held.current_site_code
      WHERE held.parcel_id=c.parcel_id AND held.shipment_id=d.shipment_id
       AND held.current_holder_kind='SITE' AND held.current_courier_id IS NULL
       AND intake.environment=p_environment AND intake.provenance='SIMULATION')
    AND dispatch.station_manifest_same_route(d.facts->'route',route) AND(parcel IS NULL OR c.parcel_id=parcel)
    AND(a.parcel_id IS NULL OR(a.manifest_id=editable AND a.state='DRAFT'));
  FOR row IN SELECT c.parcel_id,d.shipment_id,d.id,d.version,d.handling_version FROM dispatch.station_sort_current c
   JOIN dispatch.station_sort_decision d ON d.id=c.decision_id LEFT JOIN dispatch.station_parcel_allocation a ON a.parcel_id=c.parcel_id
   WHERE d.site_id=p_site AND EXISTS(SELECT 1 FROM dispatch.pilot_custody held
      JOIN dispatch.pilot_intake_acceptance intake ON intake.id=held.acceptance_id AND intake.shipment_id=held.shipment_id
      JOIN dispatch.carrier_site current_site ON current_site.id=p_site AND current_site.code=held.current_site_code
      WHERE held.parcel_id=c.parcel_id AND held.shipment_id=d.shipment_id
       AND held.current_holder_kind='SITE' AND held.current_courier_id IS NULL
       AND intake.environment=p_environment AND intake.provenance='SIMULATION')
    AND dispatch.station_manifest_same_route(d.facts->'route',route) AND(parcel IS NULL OR c.parcel_id=parcel)
    AND(after_id IS NULL OR c.parcel_id>after_id) AND(a.parcel_id IS NULL OR(a.manifest_id=editable AND a.state='DRAFT')) ORDER BY c.parcel_id LIMIT size+1 LOOP
   seen:=seen+1;IF seen>size THEN next_id:=last_id;EXIT;END IF;
   items:=items||jsonb_build_array(jsonb_build_object('parcelId',row.parcel_id,'shipmentId',row.shipment_id,'decisionId',row.id,'decisionVersion',row.version,'handlingVersion',row.handling_version));last_id:=row.parcel_id;
  END LOOP;RETURN jsonb_build_object('items',items,'total',total,'nextAfter',next_id);
 END IF;
 IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input) k) IS DISTINCT FROM ARRAY['after','code','destinationSiteId','limit','linkId','state']::TEXT[]
  OR(p_input->>'state' IS NOT NULL AND p_input->>'state' NOT IN('DRAFT','SEALED'))
  OR(p_input->>'code' IS NOT NULL AND p_input->>'code' !~ '^AP-M-[0-9a-f]{32}$') THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 SELECT count(*) INTO total FROM dispatch.station_manifest x WHERE x.site_id=p_site AND(p_input->>'code' IS NULL OR x.code=p_input->>'code')
  AND(p_input->>'state' IS NULL OR x.state=p_input->>'state') AND(p_input->>'linkId' IS NULL OR x.route->>'linkId'=p_input->>'linkId')
  AND(p_input->>'destinationSiteId' IS NULL OR x.route->>'destinationSiteId'=p_input->>'destinationSiteId');
 FOR m IN SELECT * FROM dispatch.station_manifest x WHERE x.site_id=p_site AND(p_input->>'code' IS NULL OR x.code=p_input->>'code')
  AND(p_input->>'state' IS NULL OR x.state=p_input->>'state') AND(p_input->>'linkId' IS NULL OR x.route->>'linkId'=p_input->>'linkId')
  AND(p_input->>'destinationSiteId' IS NULL OR x.route->>'destinationSiteId'=p_input->>'destinationSiteId') AND(after_id IS NULL OR x.id>after_id) ORDER BY x.id LIMIT size+1 LOOP
  seen:=seen+1;IF seen>size THEN next_id:=last_id;EXIT;END IF;
  items:=items||jsonb_build_array(jsonb_build_object('id',m.id,'code',m.code,'version',m.version,'state',m.state,'route',m.route,
   'itemCount',(SELECT count(*) FROM dispatch.station_manifest_item WHERE revision_id=m.revision_id),'createdAt',m.created_at,'updatedAt',m.updated_at));last_id:=m.id;
 END LOOP;RETURN jsonb_build_object('siteId',p_site,'items',items,'total',total,'nextAfter',next_id,
  'canWrite',EXISTS(SELECT 1 FROM dispatch.operational_site_assignment a WHERE a.account_id=p_actor AND a.site_id=p_site AND a.permission='STATION_MANIFEST_WRITE' AND a.state='ACTIVE' AND a.effective_from<=clock_timestamp() AND a.effective_to>clock_timestamp()),
  'canSeal',EXISTS(SELECT 1 FROM dispatch.operational_site_assignment a WHERE a.account_id=p_actor AND a.site_id=p_site AND a.permission='STATION_MANIFEST_SEAL' AND a.state='ACTIVE' AND a.effective_from<=clock_timestamp() AND a.effective_to>clock_timestamp()));
END $$;

