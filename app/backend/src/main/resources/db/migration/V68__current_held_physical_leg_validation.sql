-- Current-held physical next leg; existing function ABIs/owners/ACL retained.
-- Original handling metadata and whole-service scope never become current-holder proof.
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch'));END $$;

CREATE OR REPLACE FUNCTION dispatch.station_require_sort_facts(p_site UUID,p_environment TEXT,p_facts JSONB)
RETURNS VOID LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE route JSONB;stamp TIMESTAMPTZ:=clock_timestamp();BEGIN
 IF p_facts IS NULL OR jsonb_typeof(p_facts)<>'object'
  OR(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_facts) k) IS DISTINCT FROM
    ARRAY['bookingDatasetVersion','coverage','dropOffCode','handlingVersion','parcelId','route','shipmentId']::TEXT[] THEN
  RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 PERFORM dispatch.station_require_coverage_window(p_facts->'coverage');
 route:=p_facts->'route';
 IF jsonb_typeof(route) IS DISTINCT FROM 'object' OR
  (SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(route) k) IS DISTINCT FROM ARRAY[
   'datasetVersion','destinationAreaCode','destinationCode','destinationSiteId','destinationSiteVersion','effectiveFrom',
   'effectiveTo','linkId','linkVersion','originAreaCode','originSiteId','originSiteVersion','serviceCode']::TEXT[]
  OR p_facts->>'bookingDatasetVersion' IS NULL OR p_facts->>'bookingDatasetVersion' !~ '^[A-Z0-9][A-Z0-9_-]{0,63}$'
  OR(p_facts->>'handlingVersion')::BIGINT IS DISTINCT FROM 1 THEN
  RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 IF NOT EXISTS(SELECT 1 FROM dispatch.pilot_custody c JOIN dispatch.pilot_intake_acceptance a ON a.id=c.acceptance_id
   JOIN dispatch.carrier_site s ON s.id=a.site_id
   WHERE c.parcel_id=(p_facts->>'parcelId')::UUID AND c.shipment_id=(p_facts->>'shipmentId')::UUID
    AND c.current_holder_kind='SITE' AND EXISTS(SELECT 1 FROM dispatch.carrier_site held WHERE held.id=p_site AND held.code=c.current_site_code) AND a.environment=p_environment AND a.provenance='SIMULATION'
    AND c.station_code=s.code AND c.shipment_id=a.shipment_id) THEN
  RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 IF NOT EXISTS(SELECT 1 FROM dispatch.carrier_site_link l
   JOIN dispatch.carrier_site os ON os.id=l.from_site_id JOIN dispatch.carrier_site ds ON ds.id=l.to_site_id
   JOIN dispatch.carrier_site_version o ON o.site_id=os.id JOIN dispatch.carrier_site_version d ON d.site_id=ds.id
   WHERE l.link_id=(route->>'linkId')::UUID AND l.version=(route->>'linkVersion')::BIGINT
    AND l.from_site_id=p_site AND p_site=(route->>'originSiteId')::UUID
    AND l.to_site_id=(route->>'destinationSiteId')::UUID AND os.type IN('STATION','HUB') AND ds.code=route->>'destinationCode'
    AND l.drop_off_code=p_facts->>'dropOffCode'
    AND l.dataset_version=route->>'datasetVersion' AND(os.type<>'HUB' OR l.dataset_version=p_facts->>'bookingDatasetVersion') AND l.service_code=route->>'serviceCode'
    AND o.area_code=route->>'originAreaCode'
    AND d.area_code=route->>'destinationAreaCode' AND o.version=(route->>'originSiteVersion')::BIGINT
    AND d.version=(route->>'destinationSiteVersion')::BIGINT AND o.environment=p_environment AND d.environment=p_environment
    AND o.state='ACTIVE' AND d.state='ACTIVE' AND 'SITE_READ'=ANY(o.capabilities) AND 'SITE_READ'=ANY(d.capabilities)
    AND o.provenance='SIMULATION' AND d.provenance='SIMULATION'
    AND l.effective_from<=stamp AND(l.effective_to IS NULL OR l.effective_to>stamp)
    AND o.effective_from<=stamp AND(o.effective_to IS NULL OR o.effective_to>stamp)
    AND d.effective_from<=stamp AND(d.effective_to IS NULL OR d.effective_to>stamp)
    AND l.effective_from=(route->>'effectiveFrom')::TIMESTAMPTZ
    AND l.effective_to IS NOT DISTINCT FROM (route->>'effectiveTo')::TIMESTAMPTZ
    AND l.version=(SELECT max(x.version) FROM dispatch.carrier_site_link x WHERE x.link_id=l.link_id AND x.effective_from<=stamp)
    AND o.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x WHERE x.site_id=o.site_id AND x.effective_from<=stamp)
    AND d.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x WHERE x.site_id=d.site_id AND x.effective_from<=stamp)) THEN
  RAISE EXCEPTION 'ROUTE_STALE' USING ERRCODE='23514';END IF;
END $$;

CREATE OR REPLACE FUNCTION dispatch.station_sort_read(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_site UUID,p_operation TEXT,p_input JSONB)
RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE current_row dispatch.station_sort_current;current_decision dispatch.station_sort_decision;parcel UUID;before_version BIGINT;page_size INTEGER;items JSONB;last_version BIGINT;receipt dispatch.station_command_receipt;h BYTEA;BEGIN
 PERFORM dispatch.station_require_authority(p_actor,p_session,p_auth,p_environment,p_site,
   CASE WHEN p_operation='REPLAY' THEN 'STATION_SORT_WRITE' ELSE 'STATION_INVENTORY_READ' END);
 IF p_input IS NULL OR jsonb_typeof(p_input)<>'object' OR p_operation IS NULL OR
  p_operation NOT IN('CURRENT','CURRENT_LEG','HISTORY','COMMAND','REPLAY') THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 IF p_operation IN('COMMAND','REPLAY') THEN
  IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input) k) IS DISTINCT FROM
    (CASE WHEN p_operation='REPLAY' THEN ARRAY['command','key'] ELSE ARRAY['key'] END)::TEXT[] THEN
   RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  SELECT * INTO receipt FROM dispatch.station_command_receipt WHERE actor_id=p_actor AND site_id=p_site AND operation_key=(p_input->>'key')::UUID;
  IF NOT FOUND THEN IF p_operation='REPLAY' THEN RETURN NULL;END IF;RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
  IF receipt.operation<>'SORT_CONFIRM' THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514';END IF;
  IF p_operation='REPLAY' THEN
   h:=sha256(convert_to(jsonb_build_array('STATION_SORT_V1',p_actor,p_site,p_input->'command')::TEXT,'UTF8'));
   IF h<>receipt.input_digest THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514';END IF;
  END IF;
  RETURN jsonb_set(receipt.result,'{receipt,replayed}','true'::JSONB);
 END IF;
 IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input) k) IS DISTINCT FROM
   (CASE WHEN p_operation IN('CURRENT','CURRENT_LEG') THEN ARRAY['parcelId'] ELSE ARRAY['beforeVersion','limit','parcelId'] END)::TEXT[] THEN
  RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 parcel:=(p_input->>'parcelId')::UUID;
 IF NOT EXISTS(SELECT 1 FROM dispatch.pilot_custody c JOIN dispatch.pilot_intake_acceptance a ON a.id=c.acceptance_id
   WHERE c.parcel_id=parcel AND c.current_holder_kind='SITE' AND EXISTS(SELECT 1 FROM dispatch.carrier_site held WHERE held.id=p_site AND held.code=c.current_site_code) AND a.environment=p_environment) THEN
  RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 IF p_operation='CURRENT_LEG' THEN
  SELECT * INTO current_row FROM dispatch.station_sort_current WHERE parcel_id=parcel;
  SELECT * INTO current_decision FROM dispatch.station_sort_decision WHERE id=current_row.decision_id AND site_id=p_site;
  RETURN jsonb_build_object('decision',CASE WHEN current_decision.id IS NULL THEN NULL ELSE dispatch.station_sort_json(current_decision.id) END,
   'allocated',EXISTS(SELECT 1 FROM dispatch.station_parcel_allocation WHERE parcel_id=parcel),
   'canWrite',EXISTS(SELECT 1 FROM dispatch.operational_site_assignment a WHERE a.account_id=p_actor AND a.site_id=p_site
     AND a.permission='STATION_SORT_WRITE' AND a.state='ACTIVE' AND a.effective_from<=clock_timestamp() AND a.effective_to>clock_timestamp()),
   'expectedDecisionVersion',coalesce(current_row.version,0));
 END IF;
 IF p_operation='CURRENT' THEN
  IF EXISTS(SELECT 1 FROM dispatch.station_sort_current c JOIN dispatch.station_sort_decision d ON d.id=c.decision_id WHERE c.parcel_id=parcel AND d.site_id<>p_site)
  THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
  RETURN jsonb_build_object('decision',(SELECT dispatch.station_sort_json(d.decision_id) FROM dispatch.station_sort_current d WHERE d.parcel_id=parcel),
   'allocated',EXISTS(SELECT 1 FROM dispatch.station_parcel_allocation WHERE parcel_id=parcel),
   'canWrite',EXISTS(SELECT 1 FROM dispatch.operational_site_assignment a WHERE a.account_id=p_actor AND a.site_id=p_site
     AND a.permission='STATION_SORT_WRITE' AND a.state='ACTIVE' AND a.effective_from<=clock_timestamp() AND a.effective_to>clock_timestamp()));
 END IF;
 before_version:=(p_input->>'beforeVersion')::BIGINT;page_size:=(p_input->>'limit')::INTEGER;
 IF page_size IS NULL OR page_size NOT BETWEEN 1 AND 50 OR before_version<1 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 SELECT coalesce(jsonb_agg(dispatch.station_sort_json(id) ORDER BY version DESC),'[]'::JSONB),min(version)
  INTO items,last_version FROM(SELECT id,version FROM dispatch.station_sort_decision WHERE parcel_id=parcel AND site_id=p_site
    AND(before_version IS NULL OR version<before_version) ORDER BY version DESC LIMIT page_size) page;
 RETURN jsonb_build_object('items',items,'nextBeforeVersion',CASE WHEN EXISTS(SELECT 1 FROM dispatch.station_sort_decision
   WHERE parcel_id=parcel AND site_id=p_site AND version<last_version) THEN last_version END);
END $$;

CREATE OR REPLACE FUNCTION dispatch.station_manifest_route(p_site UUID,p_environment TEXT,p_ref JSONB) RETURNS JSONB
LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE route JSONB;stamp TIMESTAMPTZ:=clock_timestamp();BEGIN
 IF p_ref IS NULL OR jsonb_typeof(p_ref)<>'object' OR(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_ref) k)
  IS DISTINCT FROM ARRAY['destinationSiteId','destinationSiteVersion','linkId','linkVersion','originSiteVersion']::TEXT[] THEN
  RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 SELECT jsonb_build_object('originSiteId',os.id,'originSiteVersion',o.version,'destinationSiteId',ds.id,
  'destinationCode',ds.code,'destinationSiteVersion',d.version,'linkId',l.link_id,'linkVersion',l.version,
  'datasetVersion',l.dataset_version,'serviceCode',l.service_code,'originAreaCode',o.area_code,'destinationAreaCode',d.area_code,
  'effectiveFrom',l.effective_from,'effectiveTo',l.effective_to) INTO route
 FROM dispatch.carrier_site_link l JOIN dispatch.carrier_site os ON os.id=l.from_site_id
 JOIN dispatch.carrier_site ds ON ds.id=l.to_site_id JOIN dispatch.carrier_site_version o ON o.site_id=os.id
 JOIN dispatch.carrier_site_version d ON d.site_id=ds.id
 WHERE l.from_site_id=p_site AND os.type IN('STATION','HUB') AND ds.type IN('STATION','HUB')
  AND l.link_id=(p_ref->>'linkId')::UUID AND l.version=(p_ref->>'linkVersion')::BIGINT
  AND ds.id=(p_ref->>'destinationSiteId')::UUID AND d.version=(p_ref->>'destinationSiteVersion')::BIGINT
  AND o.version=(p_ref->>'originSiteVersion')::BIGINT AND ((os.type='STATION' AND l.area_code=o.area_code AND l.drop_off_code=os.code AND 'STATION_INTAKE'=ANY(o.capabilities)) OR(os.type='HUB' AND 'LINEHAUL_RECEIVING'=ANY(o.capabilities)))
  AND o.environment=p_environment AND d.environment=p_environment AND o.provenance='SIMULATION' AND d.provenance='SIMULATION'
  AND o.state='ACTIVE' AND d.state='ACTIVE' AND 'SITE_READ'=ANY(o.capabilities)  AND 'SITE_READ'=ANY(d.capabilities)
  AND l.effective_from<=stamp AND(l.effective_to IS NULL OR l.effective_to>stamp)
  AND o.effective_from<=stamp AND(o.effective_to IS NULL OR o.effective_to>stamp)
  AND d.effective_from<=stamp AND(d.effective_to IS NULL OR d.effective_to>stamp)
  AND l.version=(SELECT max(x.version) FROM dispatch.carrier_site_link x WHERE x.link_id=l.link_id AND x.effective_from<=stamp)
  AND o.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x WHERE x.site_id=o.site_id AND x.effective_from<=stamp)
  AND d.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x WHERE x.site_id=d.site_id AND x.effective_from<=stamp);
 IF route IS NULL THEN RAISE EXCEPTION 'ROUTE_STALE' USING ERRCODE='23514';END IF;RETURN route;
END $$;

CREATE OR REPLACE FUNCTION dispatch.linehaul_source(p_site UUID,p_manifest UUID,p_version BIGINT,p_seal UUID,p_environment TEXT,p_current_route BOOLEAN)
RETURNS JSONB LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE m dispatch.station_manifest;s dispatch.station_manifest_seal;items JSONB;BEGIN
 SELECT * INTO m FROM dispatch.station_manifest WHERE id=p_manifest AND site_id=p_site;
 IF m.id IS NULL THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 IF m.version<>p_version THEN RAISE EXCEPTION 'PRECONDITION_STALE' USING ERRCODE='23514';END IF;
 SELECT * INTO s FROM dispatch.station_manifest_seal WHERE id=p_seal AND manifest_id=m.id AND revision_id=m.revision_id AND manifest_version=m.version AND site_id=p_site;
 IF m.state<>'SEALED' OR s.id IS NULL THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 items:=dispatch.station_manifest_items(m.revision_id);
 IF jsonb_array_length(items) NOT BETWEEN 1 AND 200 OR EXISTS(
  SELECT 1 FROM dispatch.station_manifest_item i LEFT JOIN dispatch.pilot_custody c ON c.parcel_id=i.parcel_id AND c.shipment_id=i.shipment_id
  LEFT JOIN dispatch.pilot_intake_acceptance ia ON ia.id=c.acceptance_id
  LEFT JOIN dispatch.station_parcel_allocation a ON a.parcel_id=i.parcel_id
  WHERE i.revision_id=m.revision_id AND(c.parcel_id IS NULL OR ia.environment<>p_environment OR ia.provenance<>'SIMULATION'
   OR c.current_holder_kind<>'SITE' OR c.current_site_code<>(SELECT code FROM dispatch.carrier_site WHERE id=p_site) OR a.parcel_id IS NULL OR a.manifest_id<>m.id OR a.site_id<>p_site OR a.state<>'SEALED' OR a.decision_id<>i.decision_id OR a.decision_version<>i.decision_version))
  OR(SELECT count(*) FROM dispatch.station_parcel_allocation a WHERE a.manifest_id=m.id)<>jsonb_array_length(items) THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 IF p_current_route AND NOT dispatch.station_manifest_same_route(m.route,dispatch.station_manifest_route(p_site,p_environment,dispatch.station_manifest_reference(m.route))) THEN RAISE EXCEPTION 'ROUTE_STALE' USING ERRCODE='23514';END IF;
 RETURN jsonb_build_object('manifestId',m.id,'manifestVersion',m.version,'sealId',s.id,'revisionId',m.revision_id,'route',m.route,'items',items);
END $$;
