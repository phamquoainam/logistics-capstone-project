-- V79: accepted bb5 SOURCE/TEST approval RPC2, retained routing and existing Network open-work.
-- Reuses the three V77 private tables; supplies only the second approved Runtime RPC.
DO $$ DECLARE owner_name NAME;BEGIN
 SELECT pg_get_userbyid(nspowner) INTO owner_name FROM pg_namespace WHERE nspname='dispatch';
 IF NOT EXISTS(SELECT 1 FROM pg_roles WHERE rolname=owner_name AND NOT rolcanlogin AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
  OR pg_has_role('${runtimeRole}',owner_name,'MEMBER') THEN RAISE EXCEPTION 'LINEHAUL_NOLOGIN_OWNER_REQUIRED';END IF;
 EXECUTE format('SET LOCAL ROLE %I',owner_name);
END $$;

CREATE OR REPLACE FUNCTION dispatch.linehaul_reroute_id(p_value JSONB,p_nullable BOOLEAN DEFAULT FALSE) RETURNS UUID
LANGUAGE plpgsql IMMUTABLE SET search_path=pg_catalog AS $$
DECLARE result UUID;BEGIN
 IF p_nullable AND p_value='null'::JSONB THEN RETURN NULL;END IF;
 IF jsonb_typeof(p_value) IS DISTINCT FROM 'string' OR p_value#>>'{}' !~ '^[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}$'
 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 result:=(p_value#>>'{}')::UUID;
 IF result='00000000-0000-0000-0000-000000000000' THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;RETURN result;
END $$;
CREATE OR REPLACE FUNCTION dispatch.linehaul_reroute_number(p_value JSONB,p_zero BOOLEAN DEFAULT FALSE) RETURNS BIGINT
LANGUAGE plpgsql IMMUTABLE SET search_path=pg_catalog AS $$
DECLARE result NUMERIC;BEGIN
 IF jsonb_typeof(p_value) IS DISTINCT FROM 'number' OR p_value#>>'{}' !~ '^(0|[1-9][0-9]*)$'
 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 result:=(p_value#>>'{}')::NUMERIC;
 IF result<(CASE WHEN p_zero THEN 0 ELSE 1 END) OR result>9007199254740991 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;RETURN result::BIGINT;
END $$;
CREATE OR REPLACE FUNCTION dispatch.linehaul_reroute_validate_command(p_command JSONB) RETURNS VOID
LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE key TEXT;selection JSONB;link JSONB;ids UUID[]:='{}';links UUID[];rid UUID;rv BIGINT;BEGIN
 IF jsonb_typeof(p_command) IS DISTINCT FROM 'object' OR(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_command)k)
  IS DISTINCT FROM ARRAY['assignmentId','assignmentVersion','cargoRevision','expectedVersion','manifestId','manifestVersion','reason','reportId','routeRevisionId','routeVersion','sealId','selections','tripId']::TEXT[]
 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 FOREACH key IN ARRAY ARRAY['tripId','reportId','assignmentId','manifestId','sealId'] LOOP PERFORM dispatch.linehaul_reroute_id(p_command->key);END LOOP;
 FOREACH key IN ARRAY ARRAY['expectedVersion','assignmentVersion','manifestVersion'] LOOP PERFORM dispatch.linehaul_reroute_number(p_command->key);END LOOP;
 rv:=dispatch.linehaul_reroute_number(p_command->'routeVersion',TRUE);rid:=dispatch.linehaul_reroute_id(p_command->'routeRevisionId',TRUE);
 IF(rv=0)<>(rid IS NULL) OR rv>=9007199254740991 OR(p_command->>'expectedVersion')::BIGINT>=9007199254740991
  OR jsonb_typeof(p_command->'cargoRevision') IS DISTINCT FROM 'string' OR p_command->>'cargoRevision' !~ '^[a-f0-9]{64}$'
  OR jsonb_typeof(p_command->'reason') IS DISTINCT FROM 'string' OR NOT dispatch.linehaul_incident_reason_valid(p_command->>'reason')
  OR jsonb_typeof(p_command->'selections') IS DISTINCT FROM 'array' OR jsonb_array_length(p_command->'selections') NOT BETWEEN 1 AND 200
 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 FOR selection IN SELECT value FROM jsonb_array_elements(p_command->'selections') LOOP
  IF jsonb_typeof(selection) IS DISTINCT FROM 'object' OR(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(selection)k) IS DISTINCT FROM ARRAY['links','shipmentId']::TEXT[]
   OR jsonb_typeof(selection->'links') IS DISTINCT FROM 'array' OR jsonb_array_length(selection->'links') NOT BETWEEN 1 AND 5
  THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  rid:=dispatch.linehaul_reroute_id(selection->'shipmentId');IF rid=ANY(ids) THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;ids:=array_append(ids,rid);links:='{}';
  FOR link IN SELECT value FROM jsonb_array_elements(selection->'links') LOOP
   IF jsonb_typeof(link) IS DISTINCT FROM 'object' OR(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(link)k)
    IS DISTINCT FROM ARRAY['destinationSiteId','destinationSiteVersion','linkId','linkVersion','originSiteId','originSiteVersion']::TEXT[]
   THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
   FOREACH key IN ARRAY ARRAY['linkId','originSiteId','destinationSiteId'] LOOP PERFORM dispatch.linehaul_reroute_id(link->key);END LOOP;
   FOREACH key IN ARRAY ARRAY['linkVersion','originSiteVersion','destinationSiteVersion'] LOOP PERFORM dispatch.linehaul_reroute_number(link->key);END LOOP;
   rid:=(link->>'linkId')::UUID;IF rid=ANY(links) THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;links:=array_append(links,rid);
  END LOOP;
 END LOOP;
END $$;

-- Constraint validation of exact supplied Network facts. Discovery/selection stays
-- in the existing public Network engine; this helper never chooses a business route.
CREATE OR REPLACE FUNCTION dispatch.linehaul_reroute_network_leg(p_environment TEXT,p_booked JSONB,p_leg JSONB) RETURNS VOID
LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE stamp TIMESTAMPTZ:=clock_timestamp();key TEXT;counted INTEGER;BEGIN
 IF jsonb_typeof(p_leg) IS DISTINCT FROM 'object' OR(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_leg)k)
  IS DISTINCT FROM ARRAY['datasetVersion','destinationAreaCode','destinationCode','destinationSiteId','destinationSiteVersion','effectiveFrom','effectiveTo','linkId','linkVersion','originAreaCode','originSiteId','originSiteVersion','serviceCode']::TEXT[]
 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 FOREACH key IN ARRAY ARRAY['originSiteId','destinationSiteId','linkId'] LOOP PERFORM dispatch.linehaul_reroute_id(p_leg->key);END LOOP;
 FOREACH key IN ARRAY ARRAY['originSiteVersion','destinationSiteVersion','linkVersion'] LOOP PERFORM dispatch.linehaul_reroute_number(p_leg->key);END LOOP;
 IF EXISTS(SELECT 1 FROM unnest(ARRAY['datasetVersion','destinationAreaCode','destinationCode','effectiveFrom','originAreaCode','serviceCode'])x(k) WHERE jsonb_typeof(p_leg->k) IS DISTINCT FROM 'string')
  OR jsonb_typeof(p_leg->'effectiveTo') NOT IN('string','null') THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 SELECT count(*) INTO counted FROM dispatch.carrier_site_link l
  JOIN dispatch.carrier_site os ON os.id=l.from_site_id JOIN dispatch.carrier_site ds ON ds.id=l.to_site_id
  JOIN dispatch.carrier_site_version o ON o.site_id=os.id JOIN dispatch.carrier_site_version d ON d.site_id=ds.id
 WHERE l.link_id=(p_leg->>'linkId')::UUID AND l.version=(p_leg->>'linkVersion')::BIGINT
  AND l.from_site_id=(p_leg->>'originSiteId')::UUID AND l.to_site_id=(p_leg->>'destinationSiteId')::UUID AND os.id<>ds.id
  AND o.version=(p_leg->>'originSiteVersion')::BIGINT AND d.version=(p_leg->>'destinationSiteVersion')::BIGINT
  AND os.type IN('STATION','HUB') AND ds.type IN('STATION','HUB') AND ds.code=p_leg->>'destinationCode'
  AND o.environment=p_environment AND d.environment=p_environment AND o.state='ACTIVE' AND d.state='ACTIVE'
  AND o.provenance='SIMULATION' AND d.provenance='SIMULATION' AND 'SITE_READ'=ANY(o.capabilities) AND 'SITE_READ'=ANY(d.capabilities) AND 'LINEHAUL_RECEIVING'=ANY(d.capabilities)
  AND l.dataset_version=p_booked->>'datasetVersion' AND l.service_code=p_booked->>'serviceCode' AND l.area_code=p_booked->>'originCode' AND l.drop_off_code=p_booked->>'dropOffCode'
  AND p_leg->>'datasetVersion'=l.dataset_version AND p_leg->>'serviceCode'=l.service_code AND p_leg->>'originAreaCode'=o.area_code AND p_leg->>'destinationAreaCode'=d.area_code
  AND l.effective_from=(p_leg->>'effectiveFrom')::TIMESTAMPTZ AND l.effective_to IS NOT DISTINCT FROM(p_leg->>'effectiveTo')::TIMESTAMPTZ
  AND l.effective_from<=stamp AND(l.effective_to IS NULL OR l.effective_to>stamp) AND o.effective_from<=stamp AND(o.effective_to IS NULL OR o.effective_to>stamp) AND d.effective_from<=stamp AND(d.effective_to IS NULL OR d.effective_to>stamp)
  AND l.version=(SELECT max(x.version) FROM dispatch.carrier_site_link x WHERE x.link_id=l.link_id AND x.effective_from<=stamp)
  AND o.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x WHERE x.site_id=os.id AND x.effective_from<=stamp)
  AND d.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x WHERE x.site_id=ds.id AND x.effective_from<=stamp);
 IF counted<>1 THEN RAISE EXCEPTION 'ROUTE_STALE' USING ERRCODE='23514';END IF;
END $$;
CREATE OR REPLACE FUNCTION dispatch.linehaul_reroute_path(p_environment TEXT,p_booked JSONB,p_path JSONB,p_start UUID,p_final UUID,p_visited UUID[],p_max INTEGER,p_allow_start BOOLEAN) RETURNS VOID
LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE leg JSONB;last_site UUID:=p_start;last_version BIGINT:=NULL;seen UUID[]:=p_visited;links UUID[]:='{}';target UUID;stamp TIMESTAMPTZ;BEGIN
 IF jsonb_typeof(p_path) IS DISTINCT FROM 'object' OR(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_path)k) IS DISTINCT FROM ARRAY['finalSiteId','finalSiteVersion','hops']::TEXT[]
  OR dispatch.linehaul_reroute_id(p_path->'finalSiteId')<>p_final OR jsonb_typeof(p_path->'hops') IS DISTINCT FROM 'array' OR jsonb_array_length(p_path->'hops')>p_max
  OR p_max NOT BETWEEN 0 AND 5 OR p_visited IS NULL OR(NOT p_allow_start AND p_start=ANY(p_visited))
 THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='23514';END IF;
 PERFORM dispatch.linehaul_reroute_number(p_path->'finalSiteVersion');seen:=array_append(seen,p_start);
 FOR leg IN SELECT value FROM jsonb_array_elements(p_path->'hops') LOOP
  PERFORM dispatch.linehaul_reroute_network_leg(p_environment,p_booked,leg);
  target:=(leg->>'destinationSiteId')::UUID;
  IF(leg->>'originSiteId')::UUID<>last_site OR(last_version IS NOT NULL AND(leg->>'originSiteVersion')::BIGINT<>last_version)
   OR target=ANY(seen) OR(leg->>'linkId')::UUID=ANY(links)
   OR(target<>p_final AND(SELECT type FROM dispatch.carrier_site WHERE id=target)<>'HUB')
  THEN RAISE EXCEPTION 'ROUTE_STALE' USING ERRCODE='23514';END IF;
  last_site:=target;last_version:=(leg->>'destinationSiteVersion')::BIGINT;seen:=array_append(seen,target);links:=array_append(links,(leg->>'linkId')::UUID);
 END LOOP;
 stamp:=clock_timestamp();
 IF last_site<>p_final OR(last_version IS NOT NULL AND last_version<>(p_path->>'finalSiteVersion')::BIGINT)
  OR NOT EXISTS(SELECT 1 FROM dispatch.carrier_site s JOIN dispatch.carrier_site_version v ON v.site_id=s.id WHERE s.id=p_final AND s.type='STATION'
   AND v.version=(p_path->>'finalSiteVersion')::BIGINT AND v.area_code=p_booked->>'destinationCode' AND v.environment=p_environment AND v.state='ACTIVE' AND v.provenance='SIMULATION'
   AND 'SITE_READ'=ANY(v.capabilities) AND 'LINEHAUL_RECEIVING'=ANY(v.capabilities) AND v.effective_from<=stamp AND(v.effective_to IS NULL OR v.effective_to>stamp)
   AND v.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x WHERE x.site_id=s.id AND x.effective_from<=stamp))
 THEN RAISE EXCEPTION 'ROUTE_STALE' USING ERRCODE='23514';END IF;
END $$;

-- Verify the discovery invariant against the SAME registered graph. No route is
-- returned/chosen here; the public source's immutable witness remains the record.
CREATE OR REPLACE FUNCTION dispatch.linehaul_reroute_unique_final(p_environment TEXT,p_booked JSONB,p_receiver UUID,p_final UUID,p_visited UUID[],p_max INTEGER) RETURNS VOID
LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE finals UUID[];stamp TIMESTAMPTZ:=clock_timestamp();BEGIN
 WITH RECURSIVE sites AS(
  SELECT s.id,s.type,v.version,v.area_code FROM dispatch.carrier_site s JOIN dispatch.carrier_site_version v ON v.site_id=s.id
  WHERE s.type IN('STATION','HUB') AND v.environment=p_environment AND v.state='ACTIVE' AND v.provenance='SIMULATION'
   AND 'SITE_READ'=ANY(v.capabilities) AND 'LINEHAUL_RECEIVING'=ANY(v.capabilities) AND v.effective_from<=stamp AND(v.effective_to IS NULL OR v.effective_to>stamp)
   AND v.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x WHERE x.site_id=s.id AND x.effective_from<=stamp)
 ), links AS(
  SELECT l.from_site_id,l.to_site_id FROM dispatch.carrier_site_link l JOIN sites o ON o.id=l.from_site_id JOIN sites d ON d.id=l.to_site_id
  WHERE l.dataset_version=p_booked->>'datasetVersion' AND l.service_code=p_booked->>'serviceCode' AND l.area_code=p_booked->>'originCode' AND l.drop_off_code=p_booked->>'dropOffCode'
   AND(d.type='HUB' OR d.area_code=p_booked->>'destinationCode') AND l.effective_from<=stamp AND(l.effective_to IS NULL OR l.effective_to>stamp)
   AND l.version=(SELECT max(x.version) FROM dispatch.carrier_site_link x WHERE x.link_id=l.link_id AND x.effective_from<=stamp)
 ), walk(site,depth,seen) AS(
  SELECT p_receiver,0,p_visited||ARRAY[p_receiver] WHERE NOT(p_receiver=ANY(p_visited))
  UNION ALL SELECT l.to_site_id,w.depth+1,w.seen||ARRAY[l.to_site_id] FROM walk w JOIN sites s ON s.id=w.site JOIN links l ON l.from_site_id=w.site
   WHERE s.type='HUB' AND w.depth<p_max AND NOT(l.to_site_id=ANY(w.seen))
 ) SELECT array_agg(DISTINCT s.id ORDER BY s.id) INTO finals FROM walk w JOIN sites s ON s.id=w.site WHERE s.type='STATION' AND s.area_code=p_booked->>'destinationCode';
 IF finals IS DISTINCT FROM ARRAY[p_final] THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='23514';END IF;
END $$;

CREATE OR REPLACE FUNCTION dispatch.linehaul_reroute_cargo(p_trip UUID) RETURNS JSONB LANGUAGE sql SET search_path=pg_catalog AS $$
 SELECT jsonb_agg(jsonb_build_object('parcelId',c.parcel_id,'shipmentId',c.shipment_id,'custodyVersion',c.custody_version,'holderKind',c.current_holder_kind,
  'siteCode',c.current_site_code,'courierId',c.current_courier_id,'movementId',c.current_movement_id) ORDER BY c.parcel_id)
 FROM dispatch.linehaul_trip t JOIN dispatch.station_manifest m ON m.id=t.manifest_id JOIN dispatch.station_manifest_item i ON i.revision_id=m.revision_id
 JOIN dispatch.pilot_custody c ON c.parcel_id=i.parcel_id AND c.shipment_id=i.shipment_id WHERE t.id=p_trip
$$;
CREATE OR REPLACE FUNCTION dispatch.linehaul_reroute_driver(p_driver UUID,p_environment TEXT,p_origin UUID,p_destination UUID,p_state TEXT) RETURNS VOID
LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE action TEXT;BEGIN
 action:=CASE WHEN p_state='ASSIGNED' THEN 'LINEHAUL_HANDOVER' ELSE 'LINEHAUL_TRANSPORT' END;
 IF p_state NOT IN('ASSIGNED','HANDOVER_CONFIRMED','IN_TRANSIT') OR dispatch.linehaul_driver(p_driver,p_environment,p_origin,p_destination) IS NULL
  OR EXISTS(SELECT 1 FROM unnest(ARRAY[p_origin,p_destination])x(site) WHERE NOT EXISTS(
   SELECT 1 FROM dispatch.operational_site_assignment g WHERE g.account_id=p_driver AND g.site_id=x.site AND g.permission=action AND g.state='ACTIVE'
    AND g.effective_from<=clock_timestamp() AND g.effective_to>clock_timestamp()))
 THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
END $$;

CREATE OR REPLACE FUNCTION dispatch.linehaul_reroute_validate_sources(p_environment TEXT,p_before JSONB,p_command JSONB,p_preparation JSONB) RETURNS VOID
LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE policy dispatch.linehaul_reroute_policy;parcel JSONB;shipment JSONB;original JSONB;alternate JSONB;booked JSONB;selected JSONB;witness JSONB;
 binding RECORD;actual JSONB;ids UUID[];expected UUID[];shipments UUID[]:='{}';parcel_count INTEGER:=0;visited UUID[];current_original JSONB;
 s orders.pilot_shipment;rr orders.delivery_restriction_revision;service TEXT;trip UUID;origin UUID;receiver UUID;final UUID;BEGIN
 policy:=dispatch.linehaul_reroute_current_policy(p_environment);
 IF jsonb_typeof(p_preparation) IS DISTINCT FROM 'object' OR(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_preparation)k)
  IS DISTINCT FROM ARRAY['cargoRevision','effectiveLeg','parcels','policyVersion','shipments']::TEXT[]
  OR dispatch.linehaul_reroute_number(p_preparation->'policyVersion')<>policy.version OR policy.version<>(p_before#>>'{policy,version}')::BIGINT
  OR p_preparation->>'cargoRevision' IS DISTINCT FROM p_before->>'cargoRevision' OR p_preparation->>'cargoRevision' IS DISTINCT FROM p_command->>'cargoRevision'
  OR jsonb_typeof(p_preparation->'parcels') IS DISTINCT FROM 'array' OR jsonb_array_length(p_preparation->'parcels')<>jsonb_array_length(p_before->'cargo')
  OR jsonb_array_length(p_preparation->'parcels') NOT BETWEEN 1 AND policy.max_parcels OR jsonb_typeof(p_preparation->'shipments') IS DISTINCT FROM 'array'
  OR jsonb_array_length(p_preparation->'shipments')<>jsonb_array_length(p_command->'selections')
 THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='23514';END IF;
 trip:=(p_before#>>'{trip,id}')::UUID;origin:=(p_before#>>'{trip,route,originSiteId}')::UUID;receiver:=(p_before#>>'{trip,route,destinationSiteId}')::UUID;
 SELECT array_agg(x::UUID ORDER BY x::UUID) INTO visited FROM jsonb_array_elements_text(p_before->'visitedSiteIds')x;
 SELECT array_agg((x->>'parcelId')::UUID ORDER BY(x->>'parcelId')::UUID) INTO expected FROM jsonb_array_elements(p_before->'cargo')x;
 SELECT array_agg(dispatch.linehaul_reroute_id(x->'parcelId') ORDER BY(x->>'parcelId')::UUID) INTO ids FROM jsonb_array_elements(p_preparation->'parcels')x;
 IF ids IS DISTINCT FROM expected OR cardinality(ids)<>(SELECT count(DISTINCT x) FROM unnest(ids)x)
 THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='23514';END IF;
 FOR parcel IN SELECT value FROM jsonb_array_elements(p_preparation->'parcels') ORDER BY(value->>'parcelId')::UUID LOOP
  IF jsonb_typeof(parcel) IS DISTINCT FROM 'object' OR(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(parcel)k)
   IS DISTINCT FROM ARRAY['cancellation','classification','datasetVersion','destinationCode','dropOffCode','hold','originCode','parcelId','policyReference','policyVersion','restriction','restrictionRevision','restrictionSource','returnDisposition','serviceCode','shipmentId']::TEXT[]
   OR EXISTS(SELECT 1 FROM unnest(ARRAY['cancellation','classification','datasetVersion','destinationCode','dropOffCode','hold','originCode','policyReference','policyVersion','restriction','returnDisposition','serviceCode'])x(k) WHERE jsonb_typeof(parcel->k) IS DISTINCT FROM 'string')
   OR NOT EXISTS(SELECT 1 FROM jsonb_array_elements(p_before->'cargo')x WHERE x->'parcelId'=parcel->'parcelId' AND x->'shipmentId'=parcel->'shipmentId')
  THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='23514';END IF;
  PERFORM dispatch.linehaul_reroute_id(parcel->'restrictionSource');PERFORM dispatch.linehaul_reroute_number(parcel->'restrictionRevision');
  -- Same owning V69 revision lock/order as the public restriction port. Read-only
  -- invariant comparisons do not create a second restriction policy or writer.
  PERFORM pg_advisory_xact_lock(hashtextextended('orders.delivery_restriction_revision/v1:'||(parcel->>'parcelId'),0));
  SELECT x.* INTO s FROM orders.pilot_shipment x JOIN orders.pilot_parcel p ON p.shipment_id=x.id WHERE p.id=(parcel->>'parcelId')::UUID AND x.id=(parcel->>'shipmentId')::UUID AND x.booking_state='CONFIRMED';
  SELECT service_code INTO service FROM pricing.pilot_tariff_version WHERE version=s.quote_snapshot->>'tariffVersion';
  SELECT * INTO rr FROM orders.delivery_restriction_revision WHERE parcel_id=(parcel->>'parcelId')::UUID AND shipment_id=s.id ORDER BY revision DESC LIMIT 1;
  IF s.id IS NULL OR service IS NULL OR rr.parcel_id IS NULL OR parcel->>'serviceCode' IS DISTINCT FROM service
   OR EXISTS(SELECT 1 FROM unnest(ARRAY['datasetVersion','originCode','destinationCode','classification','dropOffCode'])x(k) WHERE parcel->>k IS DISTINCT FROM s.quote_snapshot#>>ARRAY['route',k])
   OR(parcel->>'restrictionSource')::UUID IS DISTINCT FROM rr.source_reference OR(parcel->>'restrictionRevision')::BIGINT<>rr.revision
   OR parcel->>'policyReference' IS DISTINCT FROM rr.policy_reference OR parcel->>'policyVersion' IS DISTINCT FROM rr.policy_version
   OR ARRAY[parcel->>'restriction',parcel->>'hold',parcel->>'cancellation',parcel->>'returnDisposition'] IS DISTINCT FROM ARRAY[rr.restriction_disposition,rr.hold_disposition,rr.cancellation_disposition,rr.return_disposition]::TEXT[]
   OR EXISTS(SELECT 1 FROM unnest(ARRAY[rr.restriction_disposition,rr.hold_disposition,rr.cancellation_disposition,rr.return_disposition])x(v) WHERE v NOT IN('CLEAR','NOT_APPLICABLE'))
  THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 END LOOP;
 FOR shipment IN SELECT value FROM jsonb_array_elements(p_preparation->'shipments') ORDER BY(value->>'shipmentId')::UUID LOOP
  IF jsonb_typeof(shipment) IS DISTINCT FROM 'object' OR(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(shipment)k) IS DISTINCT FROM ARRAY['alternate','originalFinal','parcelIds','shipmentId']::TEXT[]
   OR jsonb_typeof(shipment->'parcelIds') IS DISTINCT FROM 'array' THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='23514';END IF;
  final:=dispatch.linehaul_reroute_id(shipment->'shipmentId');IF final=ANY(shipments) THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='23514';END IF;shipments:=array_append(shipments,final);
  SELECT value INTO booked FROM jsonb_array_elements(p_preparation->'parcels') WHERE value->'shipmentId'=shipment->'shipmentId' ORDER BY(value->>'parcelId')::UUID LIMIT 1;
  IF booked IS NULL OR EXISTS(SELECT 1 FROM jsonb_array_elements(p_preparation->'parcels')x WHERE x->'shipmentId'=shipment->'shipmentId'
   AND ROW(x->>'serviceCode',x->>'datasetVersion',x->>'originCode',x->>'destinationCode',x->>'classification',x->>'dropOffCode') IS DISTINCT FROM ROW(booked->>'serviceCode',booked->>'datasetVersion',booked->>'originCode',booked->>'destinationCode',booked->>'classification',booked->>'dropOffCode'))
  THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='23514';END IF;
  SELECT array_agg(dispatch.linehaul_reroute_id(x) ORDER BY(x#>>'{}')::UUID) INTO ids FROM jsonb_array_elements(shipment->'parcelIds')x;
  SELECT array_agg((x->>'parcelId')::UUID ORDER BY(x->>'parcelId')::UUID) INTO expected FROM jsonb_array_elements(p_before->'cargo')x WHERE x->'shipmentId'=shipment->'shipmentId';
  IF ids IS DISTINCT FROM expected OR NOT dispatch.linehaul_reroute_uuid_set(ids) THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='23514';END IF;parcel_count:=parcel_count+cardinality(ids);
  original:=shipment->'originalFinal';alternate:=shipment->'alternate';
  IF jsonb_typeof(original) IS DISTINCT FROM 'object' OR(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(original)k) IS DISTINCT FROM ARRAY['finalSiteId','finalSiteVersion','originalContinuation','shipmentId']::TEXT[]
   OR original->'shipmentId' IS DISTINCT FROM shipment->'shipmentId' OR jsonb_typeof(original->'originalContinuation') IS DISTINCT FROM 'array'
  THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='23514';END IF;
  final:=dispatch.linehaul_reroute_id(original->'finalSiteId');PERFORM dispatch.linehaul_reroute_number(original->'finalSiteVersion');
  IF(p_before#>>'{effectiveRoute,routeVersion}')::BIGINT=0 THEN
   witness:=jsonb_build_object('finalSiteId',final,'finalSiteVersion',(original->>'finalSiteVersion')::BIGINT,'hops',original->'originalContinuation');
   PERFORM dispatch.linehaul_reroute_path(p_environment,booked,witness,receiver,final,visited,policy.max_continuation_links,FALSE);
   PERFORM dispatch.linehaul_reroute_unique_final(p_environment,booked,receiver,final,visited,policy.max_continuation_links);
  ELSE
   SELECT value INTO current_original FROM jsonb_array_elements(p_before->'originalFinals')x(value) WHERE value->'shipmentId'=shipment->'shipmentId';
   IF original IS DISTINCT FROM current_original THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
  END IF;
  PERFORM dispatch.linehaul_reroute_path(p_environment,booked,alternate,origin,final,visited,policy.max_continuation_links+1,TRUE);
  IF jsonb_array_length(alternate->'hops')<1 OR alternate#>'{hops,0}' IS DISTINCT FROM p_preparation->'effectiveLeg'
   OR alternate#>>'{hops,0,destinationSiteId}' IS NOT DISTINCT FROM p_before#>>'{effectiveRoute,effectiveLeg,destinationSiteId}'
  THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
  SELECT jsonb_agg(jsonb_build_object('linkId',x->'linkId','linkVersion',x->'linkVersion','originSiteId',x->'originSiteId','originSiteVersion',x->'originSiteVersion','destinationSiteId',x->'destinationSiteId','destinationSiteVersion',x->'destinationSiteVersion') ORDER BY n)
   INTO actual FROM jsonb_array_elements(alternate->'hops') WITH ORDINALITY q(x,n);
  SELECT value->'links' INTO selected FROM jsonb_array_elements(p_command->'selections')x(value) WHERE value->'shipmentId'=shipment->'shipmentId';
  IF actual IS DISTINCT FROM selected THEN RAISE EXCEPTION 'ROUTE_STALE' USING ERRCODE='23514';END IF;
 END LOOP;
 IF parcel_count<>jsonb_array_length(p_before->'cargo') OR cardinality(shipments)<>(SELECT count(DISTINCT x->>'shipmentId') FROM jsonb_array_elements(p_before->'cargo')x)
 THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='23514';END IF;
END $$;

CREATE OR REPLACE FUNCTION dispatch.linehaul_reroute_complete(p_receipt dispatch.station_command_receipt) RETURNS VOID
LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE r dispatch.linehaul_reroute_revision;t dispatch.linehaul_trip;a dispatch.linehaul_trip_assignment;v dispatch.linehaul_trip_revision;
 command JSONB;before JSONB;prep JSONB;cargo JSONB;policy dispatch.linehaul_reroute_policy;item dispatch.linehaul_reroute_item;shipment JSONB;parcels UUID[];BEGIN
 IF p_receipt.operation<>'LINEHAUL_REROUTE_APPROVE' OR p_receipt.permission<>'TRANSFER_REROUTE'
  OR(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_receipt.facts)k) IS DISTINCT FROM ARRAY['command','revisionId']::TEXT[]
 THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 command:=p_receipt.facts->'command';PERFORM dispatch.linehaul_reroute_validate_command(command);
 SELECT * INTO r FROM dispatch.linehaul_reroute_revision WHERE id=(p_receipt.facts->>'revisionId')::UUID AND trip_id=p_receipt.target_id;
 IF r.id IS NULL THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 PERFORM dispatch.linehaul_reroute_record_admit(p_receipt.actor_id,p_receipt.session_id,p_receipt.security_version,p_receipt.environment,r.id);
 policy:=dispatch.linehaul_reroute_current_policy(p_receipt.environment);before:=r.source_facts->'before';prep:=r.source_facts->'preparation';
 SELECT * INTO t FROM dispatch.linehaul_trip WHERE id=r.trip_id;
 SELECT * INTO a FROM dispatch.linehaul_trip_assignment WHERE id=t.assignment_id AND trip_id=t.id;
 SELECT * INTO v FROM dispatch.linehaul_trip_revision WHERE id=t.revision_id AND trip_id=t.id;
 IF t.id IS NULL OR a.id IS NULL OR v.id IS NULL OR t.version<>r.trip_version OR v.version<>r.trip_version OR t.current_reroute_revision_id IS DISTINCT FROM r.id OR v.reroute_revision_id IS DISTINCT FROM r.id
  OR r.policy_version<>policy.version OR r.policy_snapshot IS DISTINCT FROM before->'policy' OR r.reason IS DISTINCT FROM command->>'reason'
  OR r.assignment_id<>a.id OR r.assignment_version<>a.version OR v.assignment_id<>a.id
  OR t.assignment_id IS DISTINCT FROM(command->>'assignmentId')::UUID OR a.version<>(command->>'assignmentVersion')::BIGINT
  OR t.manifest_id IS DISTINCT FROM(command->>'manifestId')::UUID OR t.manifest_version<>(command->>'manifestVersion')::BIGINT OR t.seal_id IS DISTINCT FROM(command->>'sealId')::UUID
  OR t.version<>(command->>'expectedVersion')::BIGINT+1 OR t.state IS DISTINCT FROM before#>>'{trip,state}' OR t.updated_by<>r.actor_id OR t.updated_at<>r.approved_at
  OR r.previous_revision_id IS DISTINCT FROM(command->>'routeRevisionId')::UUID OR r.route_version<>(command->>'routeVersion')::BIGINT+1
  OR r.origin_site_id<>t.origin_site_id OR r.previous_destination_site_id IS DISTINCT FROM(before#>>'{effectiveRoute,effectiveLeg,destinationSiteId}')::UUID
  OR r.destination_site_id IS DISTINCT FROM(prep#>>'{effectiveLeg,destinationSiteId}')::UUID OR r.effective_leg IS DISTINCT FROM prep->'effectiveLeg'
  OR r.original_route IS DISTINCT FROM before#>'{trip,route}' OR r.manifest_id<>t.manifest_id OR r.manifest_version<>t.manifest_version OR r.seal_id<>t.seal_id
  OR r.basis_report_id IS DISTINCT FROM(command->>'reportId')::UUID OR p_receipt.result_version<>r.trip_version
  OR ROW(r.actor_id,r.origin_site_id,r.operation_key,r.session_id,r.security_version,r.request_id,r.environment,r.audit_id,r.approved_at)
   IS DISTINCT FROM ROW(p_receipt.actor_id,p_receipt.site_id,p_receipt.operation_key,p_receipt.session_id,p_receipt.security_version,p_receipt.request_id,p_receipt.environment,p_receipt.audit_id,p_receipt.created_at)
  OR ROW(v.actor_id,v.site_id,v.operation_key,v.recorded_at) IS DISTINCT FROM ROW(r.actor_id,r.origin_site_id,r.operation_key,r.approved_at)
  OR p_receipt.input_digest IS DISTINCT FROM sha256(convert_to(jsonb_build_array('LINEHAUL_REROUTE_1',r.actor_id,r.origin_site_id,r.environment,command)::TEXT,'UTF8'))
  OR NOT EXISTS(SELECT 1 FROM dispatch.linehaul_reroute_revision x WHERE x.id=r.id AND x.xmin::TEXT=pg_current_xact_id()::TEXT)
  OR NOT EXISTS(SELECT 1 FROM dispatch.linehaul_trip_revision x WHERE x.id=v.id AND x.xmin::TEXT=pg_current_xact_id()::TEXT)
  OR NOT EXISTS(SELECT 1 FROM dispatch.linehaul_trip x WHERE x.id=t.id AND x.xmin::TEXT=pg_current_xact_id()::TEXT)
  OR EXISTS(SELECT 1 FROM dispatch.linehaul_transport_event e WHERE e.trip_id=t.id AND e.kind='ARRIVE') OR EXISTS(SELECT 1 FROM dispatch.linehaul_receiving_scan s WHERE s.trip_id=t.id)
  OR EXISTS(SELECT 1 FROM dispatch.linehaul_receiving_receipt s WHERE s.trip_id=t.id)
 THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 PERFORM dispatch.linehaul_handover_manifest(t.id);cargo:=dispatch.linehaul_reroute_cargo(t.id);
 IF cargo IS DISTINCT FROM before->'cargo' OR encode(sha256(convert_to(cargo::TEXT,'UTF8')),'hex') IS DISTINCT FROM command->>'cargoRevision'
 THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 PERFORM dispatch.linehaul_reroute_driver(a.driver_id,r.environment,r.origin_site_id,r.destination_site_id,t.state);
 PERFORM dispatch.linehaul_reroute_validate_sources(r.environment,before,command,prep);
 IF(SELECT count(*) FROM dispatch.linehaul_reroute_item WHERE reroute_revision_id=r.id)<>jsonb_array_length(prep->'shipments')
 THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 FOR shipment IN SELECT value FROM jsonb_array_elements(prep->'shipments') LOOP
  SELECT * INTO item FROM dispatch.linehaul_reroute_item WHERE reroute_revision_id=r.id AND shipment_id=(shipment->>'shipmentId')::UUID;
  SELECT array_agg(x::UUID ORDER BY x::UUID) INTO parcels FROM jsonb_array_elements_text(shipment->'parcelIds')x;
  IF item.reroute_revision_id IS NULL OR item.trip_id<>t.id OR item.parcel_ids IS DISTINCT FROM parcels
   OR item.original_final_site_id IS DISTINCT FROM(shipment#>>'{originalFinal,finalSiteId}')::UUID
   OR item.original_final_site_version<>(shipment#>>'{originalFinal,finalSiteVersion}')::BIGINT OR item.original_continuation IS DISTINCT FROM shipment#>'{originalFinal,originalContinuation}'
   OR item.continuation IS DISTINCT FROM((shipment#>'{alternate,hops}')-0) OR item.source_facts IS DISTINCT FROM shipment
   OR NOT EXISTS(SELECT 1 FROM dispatch.linehaul_reroute_item x WHERE x.reroute_revision_id=r.id AND x.shipment_id=item.shipment_id AND x.xmin::TEXT=pg_current_xact_id()::TEXT)
  THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 END LOOP;
 IF p_receipt.result IS DISTINCT FROM jsonb_build_object('command',command,'trip',dispatch.linehaul_reroute_original_trip_json(t.id,r.trip_version),
  'effectiveRoute',dispatch.linehaul_reroute_effective_json(t.id,r.trip_version),'revision',jsonb_build_object('id',r.id,'tripId',t.id,'tripVersion',r.trip_version,'routeVersion',r.route_version,'previousRevisionId',r.previous_revision_id,'basisReportId',r.basis_report_id,'approvedAt',r.approved_at,'policy',r.policy_snapshot),
  'receipt',jsonb_build_object('operationId',r.operation_key,'targetId',t.id,'operation','LINEHAUL_REROUTE_APPROVE','committedVersion',r.trip_version,'outcome','APPROVED','replayed',FALSE))
  OR NOT EXISTS(SELECT 1 FROM dispatch.station_command_audit x WHERE x.id=r.audit_id AND x.xmin::TEXT=pg_current_xact_id()::TEXT
   AND ROW(x.actor_id,x.site_id,x.operation_key,x.session_id,x.security_version,x.request_id,x.operation,x.target_id,x.result_version,x.input_digest,x.occurred_at)
    IS NOT DISTINCT FROM ROW(p_receipt.actor_id,p_receipt.site_id,p_receipt.operation_key,p_receipt.session_id,p_receipt.security_version,p_receipt.request_id,p_receipt.operation,p_receipt.target_id,p_receipt.result_version,p_receipt.input_digest,p_receipt.created_at))
 THEN RAISE EXCEPTION 'MANDATORY_AUDIT_REQUIRED' USING ERRCODE='23514';END IF;
END $$;

CREATE OR REPLACE FUNCTION dispatch.linehaul_reroute_command(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_site UUID,p_key UUID,p_operation TEXT,p_input JSONB)
RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE command JSONB;prep JSONB;before JSONB;old dispatch.station_command_receipt;t dispatch.linehaul_trip;revision UUID:=gen_random_uuid();trip_revision UUID:=gen_random_uuid();audit UUID:=gen_random_uuid();
 hash BYTEA;stamp TIMESTAMPTZ;request UUID;shipment JSONB;parcels UUID[];position BIGINT;result JSONB;new_version BIGINT;new_route BIGINT;destination UUID;BEGIN
 PERFORM dispatch.linehaul_reroute_admit(p_actor,p_session,p_auth,p_environment,ARRAY[p_site]);
 IF p_operation IS DISTINCT FROM 'APPROVE' OR p_key IS NULL OR p_key='00000000-0000-0000-0000-000000000000' OR current_setting('transaction_isolation')<>'read committed' OR current_setting('transaction_read_only')<>'off'
  OR jsonb_typeof(p_input) IS DISTINCT FROM 'object' OR(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input)k) IS DISTINCT FROM ARRAY['command','preparation','requestId']::TEXT[]
 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 BEGIN
 request:=dispatch.linehaul_reroute_id(p_input->'requestId');command:=p_input->'command';prep:=p_input->'preparation';PERFORM dispatch.linehaul_reroute_validate_command(command);
 hash:=sha256(convert_to(jsonb_build_array('LINEHAUL_REROUTE_1',p_actor,p_site,p_environment,command)::TEXT,'UTF8'));
 SELECT * INTO old FROM dispatch.station_command_receipt WHERE actor_id=p_actor AND site_id=p_site AND operation_key=p_key;
 IF old.operation_key IS NOT NULL THEN
  IF old.operation<>'LINEHAUL_REROUTE_APPROVE' OR old.permission<>'TRANSFER_REROUTE' OR old.environment<>p_environment OR old.input_digest IS DISTINCT FROM hash
  THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514';END IF;
  RETURN dispatch.linehaul_reroute_read(p_actor,p_session,p_auth,p_environment,p_site,'COMMAND',jsonb_build_object('key',p_key));
 END IF;
 before:=dispatch.linehaul_reroute_context(p_actor,p_session,p_auth,p_environment,p_site,(command->>'tripId')::UUID,(command->>'reportId')::UUID,'{}'::UUID[]);
 IF ROW((before#>>'{trip,version}')::BIGINT,(before#>>'{trip,assignment,id}')::UUID,(before#>>'{trip,assignment,version}')::BIGINT,(before#>>'{trip,manifestId}')::UUID,(before#>>'{trip,manifestVersion}')::BIGINT,(before#>>'{trip,seal,id}')::UUID,(before#>>'{effectiveRoute,routeVersion}')::BIGINT,(before#>>'{effectiveRoute,routeRevisionId}')::UUID,before->>'cargoRevision')
  IS DISTINCT FROM ROW((command->>'expectedVersion')::BIGINT,(command->>'assignmentId')::UUID,(command->>'assignmentVersion')::BIGINT,(command->>'manifestId')::UUID,(command->>'manifestVersion')::BIGINT,(command->>'sealId')::UUID,(command->>'routeVersion')::BIGINT,(command->>'routeRevisionId')::UUID,command->>'cargoRevision')
 THEN RAISE EXCEPTION 'PRECONDITION_STALE' USING ERRCODE='23514';END IF;
 PERFORM dispatch.linehaul_reroute_validate_sources(p_environment,before,command,prep);
 SELECT * INTO t FROM dispatch.linehaul_trip WHERE id=(command->>'tripId')::UUID FOR UPDATE;
 destination:=(prep#>>'{effectiveLeg,destinationSiteId}')::UUID;
 PERFORM dispatch.linehaul_reroute_driver((before#>>'{trip,assignment,driverId}')::UUID,p_environment,t.origin_site_id,destination,t.state);
 EXCEPTION WHEN invalid_text_representation OR numeric_value_out_of_range OR invalid_datetime_format OR datetime_field_overflow THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';
 END;
 stamp:=clock_timestamp();new_version:=t.version+1;new_route:=(command->>'routeVersion')::BIGINT+1;
 INSERT INTO dispatch.linehaul_reroute_revision(id,trip_id,trip_version,route_version,previous_revision_id,basis_report_id,assignment_id,assignment_version,manifest_id,manifest_version,seal_id,
  origin_site_id,previous_destination_site_id,destination_site_id,effective_leg,original_route,environment,policy_version,policy_snapshot,source_facts,reason,actor_id,session_id,security_version,request_id,operation_key,audit_id,approved_at)
 VALUES(revision,t.id,new_version,new_route,t.current_reroute_revision_id,(command->>'reportId')::UUID,t.assignment_id,(before#>>'{trip,assignment,version}')::BIGINT,t.manifest_id,t.manifest_version,t.seal_id,
  t.origin_site_id,(before#>>'{effectiveRoute,effectiveLeg,destinationSiteId}')::UUID,destination,prep->'effectiveLeg',before#>'{trip,route}',p_environment,(before#>>'{policy,version}')::BIGINT,before->'policy',jsonb_build_object('before',before,'preparation',prep),command->>'reason',p_actor,p_session,p_auth,request,p_key,audit,stamp);
 SELECT coalesce(max(x.position),0) INTO position FROM dispatch.linehaul_reroute_item x;
 FOR shipment IN SELECT value FROM jsonb_array_elements(prep->'shipments') ORDER BY(value->>'shipmentId')::UUID LOOP
  position:=position+1;SELECT array_agg(x::UUID ORDER BY x::UUID) INTO parcels FROM jsonb_array_elements_text(shipment->'parcelIds')x;
  INSERT INTO dispatch.linehaul_reroute_item VALUES(revision,t.id,(shipment->>'shipmentId')::UUID,parcels,(shipment#>>'{originalFinal,finalSiteId}')::UUID,(shipment#>>'{originalFinal,finalSiteVersion}')::BIGINT,
   shipment#>'{originalFinal,originalContinuation}',(shipment#>'{alternate,hops}')-0,shipment,gen_random_uuid(),position);
 END LOOP;
 INSERT INTO dispatch.linehaul_trip_revision(id,trip_id,version,assignment_id,actor_id,site_id,operation_key,recorded_at,reroute_revision_id) VALUES(trip_revision,t.id,new_version,t.assignment_id,p_actor,p_site,p_key,stamp,revision);
 UPDATE dispatch.linehaul_trip SET version=new_version,revision_id=trip_revision,current_reroute_revision_id=revision,updated_by=p_actor,updated_at=stamp WHERE id=t.id;
 result:=jsonb_build_object('command',command,'trip',dispatch.linehaul_reroute_original_trip_json(t.id,new_version),'effectiveRoute',dispatch.linehaul_reroute_effective_json(t.id,new_version),
  'revision',jsonb_build_object('id',revision,'tripId',t.id,'tripVersion',new_version,'routeVersion',new_route,'previousRevisionId',t.current_reroute_revision_id,'basisReportId',(command->>'reportId')::UUID,'approvedAt',stamp,'policy',before->'policy'),
  'receipt',jsonb_build_object('operationId',p_key,'targetId',t.id,'operation','LINEHAUL_REROUTE_APPROVE','committedVersion',new_version,'outcome','APPROVED','replayed',FALSE));
 INSERT INTO dispatch.station_command_receipt VALUES(p_actor,p_site,p_key,p_session,p_auth,request,p_environment,'LINEHAUL_REROUTE_APPROVE','TRANSFER_REROUTE',hash,t.id,new_version,result,jsonb_build_object('command',command,'revisionId',revision),audit,stamp);
 INSERT INTO dispatch.station_command_audit VALUES(audit,p_actor,p_site,p_key,p_session,p_auth,request,'LINEHAUL_REROUTE_APPROVE',t.id,new_version,hash,stamp);
 PERFORM dispatch.linehaul_reroute_complete((SELECT x FROM dispatch.station_command_receipt x WHERE x.actor_id=p_actor AND x.site_id=p_site AND x.operation_key=p_key));RETURN result;
END $$;

CREATE OR REPLACE FUNCTION dispatch.linehaul_reroute_rows() RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE r dispatch.linehaul_reroute_revision;c dispatch.station_command_receipt;BEGIN
 IF TG_TABLE_NAME='linehaul_reroute_revision' THEN SELECT * INTO r FROM dispatch.linehaul_reroute_revision WHERE id=NEW.id;
 ELSE SELECT * INTO r FROM dispatch.linehaul_reroute_revision WHERE id=NEW.reroute_revision_id;END IF;
 SELECT * INTO c FROM dispatch.station_command_receipt WHERE actor_id=r.actor_id AND site_id=r.origin_site_id AND operation_key=r.operation_key AND xmin::TEXT=pg_current_xact_id()::TEXT;
 IF c.operation_key IS NULL THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;PERFORM dispatch.linehaul_reroute_complete(c);RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER linehaul_reroute_revision_complete AFTER INSERT ON dispatch.linehaul_reroute_revision DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION dispatch.linehaul_reroute_rows();
CREATE CONSTRAINT TRIGGER linehaul_reroute_item_complete AFTER INSERT ON dispatch.linehaul_reroute_item DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION dispatch.linehaul_reroute_rows();


ALTER TABLE dispatch.station_command_receipt DROP CONSTRAINT station_command_receipt_operation_check;
ALTER TABLE dispatch.station_command_receipt ADD CONSTRAINT station_command_receipt_operation_check CHECK(operation IN(
 'SORT_CONFIRM','MANIFEST_CREATE','MANIFEST_REPLACE','MANIFEST_SEAL','TRIP_CREATE','TRIP_REASSIGN',
 'HANDOVER_OPS_SCAN','HANDOVER_OPS_CONFIRM','HANDOVER_COURIER_SCAN','HANDOVER_COURIER_CONFIRM',
 'TRANSPORT_DEPART','TRANSPORT_ARRIVE','RECEIVING_SCAN','RECEIVING_RECONCILE','RECEIVING_CONFIRM',
 'RELEASE_OPS_SCAN','RELEASE_OPS_CONFIRM','RELEASE_COURIER_SCAN','RELEASE_COURIER_CONFIRM','LINEHAUL_INCIDENT_REPORT','LINEHAUL_INCIDENT_HANDLE','LINEHAUL_REROUTE_APPROVE'));


ALTER TABLE dispatch.station_command_receipt DROP CONSTRAINT station_command_receipt_permission_check;
ALTER TABLE dispatch.station_command_receipt ADD CONSTRAINT station_command_receipt_permission_check CHECK(permission IN(
 'STATION_SORT_WRITE','STATION_MANIFEST_WRITE','STATION_MANIFEST_SEAL','TRANSFER_PREPARE','TRANSFER_HANDOVER','LINEHAUL_HANDOVER','LINEHAUL_TRANSPORT','RECEIVING_CONFIRM','DELIVERY_RELEASE','DELIVERY_LOAD_CONFIRM','LINEHAUL_INCIDENT_REPORT','TRANSFER_INCIDENT_HANDLE','TRANSFER_REROUTE'));


ALTER TABLE dispatch.station_command_receipt DROP CONSTRAINT station_command_operation_permission;
ALTER TABLE dispatch.station_command_receipt ADD CONSTRAINT station_command_operation_permission CHECK(
 (operation='SORT_CONFIRM' AND permission='STATION_SORT_WRITE') OR
 (operation IN('MANIFEST_CREATE','MANIFEST_REPLACE') AND permission='STATION_MANIFEST_WRITE') OR
 (operation='MANIFEST_SEAL' AND permission='STATION_MANIFEST_SEAL') OR
 (operation IN('TRIP_CREATE','TRIP_REASSIGN') AND permission='TRANSFER_PREPARE') OR
 (operation IN('HANDOVER_OPS_SCAN','HANDOVER_OPS_CONFIRM') AND permission='TRANSFER_HANDOVER') OR
 (operation IN('HANDOVER_COURIER_SCAN','HANDOVER_COURIER_CONFIRM') AND permission='LINEHAUL_HANDOVER') OR
 (operation IN('TRANSPORT_DEPART','TRANSPORT_ARRIVE') AND permission='LINEHAUL_TRANSPORT') OR
 (operation IN('RECEIVING_SCAN','RECEIVING_RECONCILE','RECEIVING_CONFIRM') AND permission='RECEIVING_CONFIRM') OR
 (operation IN('RELEASE_OPS_SCAN','RELEASE_OPS_CONFIRM') AND permission='DELIVERY_RELEASE') OR
 (operation IN('RELEASE_COURIER_SCAN','RELEASE_COURIER_CONFIRM') AND permission='DELIVERY_LOAD_CONFIRM') OR
 (operation='LINEHAUL_INCIDENT_REPORT' AND permission='LINEHAUL_INCIDENT_REPORT') OR
 (operation='LINEHAUL_INCIDENT_HANDLE' AND permission='TRANSFER_INCIDENT_HANDLE') OR(operation='LINEHAUL_REROUTE_APPROVE' AND permission='TRANSFER_REROUTE'));


CREATE OR REPLACE FUNCTION dispatch.check_station_command_completion() RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE m dispatch.station_manifest;r dispatch.station_manifest_revision;items JSONB;ref JSONB;BEGIN
 IF NEW.operation='LINEHAUL_REROUTE_APPROVE' THEN PERFORM dispatch.linehaul_reroute_complete(NEW);RETURN NULL;END IF;
 IF NEW.operation='LINEHAUL_INCIDENT_HANDLE' THEN PERFORM dispatch.linehaul_incident_case_complete(NEW);RETURN NULL;END IF;
 IF NEW.operation='LINEHAUL_INCIDENT_REPORT' THEN PERFORM dispatch.linehaul_incident_complete(NEW);RETURN NULL;END IF;
 IF NEW.operation IN('RELEASE_OPS_SCAN','RELEASE_OPS_CONFIRM','RELEASE_COURIER_SCAN','RELEASE_COURIER_CONFIRM') THEN PERFORM dispatch.station_release_complete_command(NEW);RETURN NULL;END IF;
 IF NEW.operation IN('TRANSPORT_DEPART','TRANSPORT_ARRIVE') THEN PERFORM dispatch.linehaul_complete_transport(NEW);RETURN NULL;END IF;
 IF NEW.operation IN('RECEIVING_SCAN','RECEIVING_RECONCILE','RECEIVING_CONFIRM') THEN PERFORM dispatch.linehaul_complete_receiving(NEW);RETURN NULL;END IF;
 IF NEW.operation LIKE 'HANDOVER_%' THEN PERFORM dispatch.linehaul_complete_handover(NEW);RETURN NULL;END IF;
 IF NEW.operation IN('TRIP_CREATE','TRIP_REASSIGN') THEN PERFORM dispatch.linehaul_complete_command(NEW);RETURN NULL;END IF;
 PERFORM dispatch.station_require_authority(NEW.actor_id,NEW.session_id,NEW.security_version,NEW.environment,NEW.site_id,NEW.permission);
 IF NEW.operation='SORT_CONFIRM' THEN
  PERFORM dispatch.station_require_sort_facts(NEW.site_id,NEW.environment,NEW.facts);
  IF NOT EXISTS(SELECT 1 FROM dispatch.station_sort_decision d WHERE d.id=NEW.target_id AND d.site_id=NEW.site_id AND d.actor_id=NEW.actor_id AND d.operation_key=NEW.operation_key AND d.version=NEW.result_version AND d.facts=NEW.facts AND d.decided_at=NEW.created_at) THEN RAISE EXCEPTION 'SORT_DECISION_RECEIPT_REQUIRED' USING ERRCODE='23514';END IF;
 ELSE
  PERFORM dispatch.station_require_coverage_window(NEW.facts->'coverage');
  SELECT * INTO m FROM dispatch.station_manifest WHERE id=NEW.target_id AND site_id=NEW.site_id;
  SELECT * INTO r FROM dispatch.station_manifest_revision WHERE manifest_id=NEW.target_id AND version=NEW.result_version;
  IF m.id IS NULL OR r.id IS NULL OR r.actor_id<>NEW.actor_id OR r.operation_key<>NEW.operation_key OR r.recorded_at<>NEW.created_at OR m.revision_id<>r.id OR m.version<>r.version OR m.state<>r.state OR m.route<>r.route THEN RAISE EXCEPTION 'MANIFEST_REVISION_REQUIRED' USING ERRCODE='23514';END IF;
  ref:=dispatch.station_manifest_reference(NEW.facts->'route');
  IF NOT dispatch.station_manifest_same_route(dispatch.station_manifest_route(NEW.site_id,NEW.environment,ref),r.route) THEN RAISE EXCEPTION 'ROUTE_STALE' USING ERRCODE='23514';END IF;
  SELECT coalesce(jsonb_agg(jsonb_build_object('parcelId',i.parcel_id,'decisionId',i.decision_id,'decisionVersion',i.decision_version,'handlingVersion',i.handling_version) ORDER BY i.parcel_id),'[]'::JSONB) INTO items FROM dispatch.station_manifest_item i WHERE i.revision_id=r.id;
  PERFORM dispatch.station_require_manifest_items(NEW.site_id,NEW.environment,r.route,items,NEW.facts->'items');
  IF EXISTS(SELECT 1 FROM dispatch.station_manifest_item i LEFT JOIN dispatch.station_parcel_allocation a ON a.parcel_id=i.parcel_id WHERE i.revision_id=r.id AND(a.parcel_id IS NULL OR a.manifest_id<>m.id OR a.site_id<>m.site_id OR a.decision_id<>i.decision_id OR a.decision_version<>i.decision_version OR a.state<>m.state))
   OR(SELECT count(*) FROM dispatch.station_parcel_allocation a WHERE a.manifest_id=m.id)<>jsonb_array_length(items)
   OR NEW.result->'manifest' IS DISTINCT FROM dispatch.station_manifest_json(m.id,r.id) THEN RAISE EXCEPTION 'MANIFEST_EXACT_SET_REQUIRED' USING ERRCODE='23514';END IF;
  IF(NEW.operation='MANIFEST_SEAL')<>(r.state='SEALED') OR(r.state='SEALED' AND(jsonb_array_length(items)=0 OR NOT EXISTS(SELECT 1 FROM dispatch.station_manifest_seal s WHERE s.manifest_id=m.id AND s.revision_id=r.id AND s.manifest_version=r.version AND s.actor_id=NEW.actor_id AND s.operation_key=NEW.operation_key AND s.sealed_at=NEW.created_at))) THEN RAISE EXCEPTION 'MANIFEST_SEAL_REQUIRED' USING ERRCODE='23514';END IF;
 END IF;
 IF NOT EXISTS(SELECT 1 FROM dispatch.station_command_audit a WHERE a.id=NEW.audit_id AND ROW(a.actor_id,a.site_id,a.operation_key,a.session_id,a.security_version,a.request_id,a.operation,a.target_id,a.result_version,a.input_digest,a.occurred_at) IS NOT DISTINCT FROM ROW(NEW.actor_id,NEW.site_id,NEW.operation_key,NEW.session_id,NEW.security_version,NEW.request_id,NEW.operation,NEW.target_id,NEW.result_version,NEW.input_digest,NEW.created_at)) THEN RAISE EXCEPTION 'MANDATORY_AUDIT_REQUIRED' USING ERRCODE='23514';END IF;RETURN NULL;
END $$;

CREATE OR REPLACE FUNCTION dispatch.check_linehaul_rows() RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE target UUID;t dispatch.linehaul_trip;r dispatch.linehaul_trip_revision;receipt dispatch.station_command_receipt;BEGIN
 IF TG_TABLE_NAME='linehaul_trip' THEN target:=NEW.id;ELSE target:=NEW.trip_id;END IF;
 SELECT * INTO t FROM dispatch.linehaul_trip WHERE id=target;
 SELECT * INTO r FROM dispatch.linehaul_trip_revision WHERE id=t.revision_id;
 SELECT * INTO receipt FROM dispatch.station_command_receipt WHERE actor_id=r.actor_id AND site_id=r.site_id AND operation_key=r.operation_key
  AND operation IN('TRIP_CREATE','TRIP_REASSIGN','HANDOVER_OPS_CONFIRM','TRANSPORT_DEPART','TRANSPORT_ARRIVE','RECEIVING_CONFIRM','LINEHAUL_REROUTE_APPROVE') AND target_id=t.id AND xmin::TEXT=pg_current_xact_id()::TEXT;
 IF receipt.operation_key IS NULL THEN RAISE EXCEPTION 'TRIP_COMMAND_RECEIPT_REQUIRED' USING ERRCODE='23514';END IF;
 IF receipt.operation='LINEHAUL_REROUTE_APPROVE' THEN PERFORM dispatch.linehaul_reroute_complete(receipt);RETURN NULL;END IF;
 IF receipt.operation IN('TRANSPORT_DEPART','TRANSPORT_ARRIVE') THEN PERFORM dispatch.linehaul_complete_transport(receipt);RETURN NULL;END IF;
 IF receipt.operation='RECEIVING_CONFIRM' THEN PERFORM dispatch.linehaul_complete_receiving(receipt);RETURN NULL;END IF;
 IF receipt.operation='HANDOVER_OPS_CONFIRM' THEN PERFORM dispatch.linehaul_complete_handover(receipt);ELSE PERFORM dispatch.linehaul_complete_command(receipt);END IF;RETURN NULL;
END $$;

CREATE OR REPLACE FUNCTION dispatch.guard_linehaul_trip_current() RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$ BEGIN
 IF TG_OP='UPDATE' AND NEW.current_reroute_revision_id IS DISTINCT FROM OLD.current_reroute_revision_id THEN
  IF NEW.current_reroute_revision_id IS NULL OR NEW.version<>OLD.version+1 OR NEW.state<>OLD.state OR OLD.state NOT IN('ASSIGNED','HANDOVER_CONFIRMED','IN_TRANSIT')
   OR ROW(NEW.id,NEW.code,NEW.manifest_id,NEW.manifest_version,NEW.seal_id,NEW.origin_site_id,NEW.destination_site_id,NEW.assignment_id,NEW.created_by,NEW.created_at)
    IS DISTINCT FROM ROW(OLD.id,OLD.code,OLD.manifest_id,OLD.manifest_version,OLD.seal_id,OLD.origin_site_id,OLD.destination_site_id,OLD.assignment_id,OLD.created_by,OLD.created_at)
   OR NOT EXISTS(SELECT 1 FROM dispatch.linehaul_reroute_revision r WHERE r.id=NEW.current_reroute_revision_id AND r.trip_id=NEW.id AND r.trip_version=NEW.version
    AND r.previous_revision_id IS NOT DISTINCT FROM OLD.current_reroute_revision_id AND r.assignment_id=NEW.assignment_id AND r.actor_id=NEW.updated_by AND r.approved_at=NEW.updated_at AND r.xmin::TEXT=pg_current_xact_id()::TEXT)
  THEN RAISE EXCEPTION 'TRIP_REVISION_REQUIRED' USING ERRCODE='23514';END IF;RETURN NEW;
 END IF;
 IF TG_OP='DELETE' OR NEW.version<>OLD.version+1 OR NOT((OLD.state='ASSIGNED' AND NEW.state IN('ASSIGNED','HANDOVER_CONFIRMED'))
  OR(OLD.state='HANDOVER_CONFIRMED' AND NEW.state='IN_TRANSIT') OR(OLD.state='IN_TRANSIT' AND NEW.state='ARRIVED')
  OR(OLD.state IN('ARRIVED','RECEIVING') AND NEW.state IN('RECEIVING','RECEIVED')))
 OR(OLD.state<>'ASSIGNED' AND NEW.assignment_id<>OLD.assignment_id)
 OR ROW(NEW.id,NEW.code,NEW.manifest_id,NEW.manifest_version,NEW.seal_id,NEW.origin_site_id,NEW.destination_site_id,NEW.created_by,NEW.created_at)
 IS DISTINCT FROM ROW(OLD.id,OLD.code,OLD.manifest_id,OLD.manifest_version,OLD.seal_id,OLD.origin_site_id,OLD.destination_site_id,OLD.created_by,OLD.created_at)
 OR(NEW.state='HANDOVER_CONFIRMED' AND NEW.assignment_id<>OLD.assignment_id)
 THEN RAISE EXCEPTION 'TRIP_REVISION_REQUIRED' USING ERRCODE='23514';END IF;RETURN NEW;
END $$;

CREATE OR REPLACE FUNCTION dispatch.linehaul_reroute_occurrences(p_environment TEXT,p_mode TEXT,p_selector UUID,p_after BIGINT,p_limit INTEGER) RETURNS JSONB
LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE items JSONB;more BOOLEAN;last_position BIGINT;BEGIN
 IF NOT identity.linehaul_source_environment_bound(p_environment)
  OR NOT EXISTS(SELECT 1 FROM dispatch.linehaul_reroute_policy WHERE environment=p_environment AND profile='NETWORK_REROUTE_LOCAL_V1')
  OR to_regprocedure('dispatch.linehaul_reroute_command(uuid,uuid,bigint,text,uuid,uuid,text,jsonb)') IS NULL
 THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='42501';END IF;
 IF p_mode IS NULL OR p_mode NOT IN('FEED_ROUTING','SHIPMENT_ROUTING','EVENT_ROUTING') OR p_after IS NULL OR p_after NOT BETWEEN 0 AND 9007199254740991
  OR p_limit IS NULL OR p_limit NOT BETWEEN 1 AND 50 OR(p_mode='FEED_ROUTING' AND p_selector IS NOT NULL)
  OR(p_mode IN('SHIPMENT_ROUTING','EVENT_ROUTING') AND(p_selector IS NULL OR p_selector='00000000-0000-0000-0000-000000000000'))
  OR(p_mode='EVENT_ROUTING' AND(p_after<>0 OR p_limit<>1)) THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 -- Same publication lock as approval. Exclude the caller's own uncommitted rows;
 -- policy expiry cannot remove retained decisions or manufacture physical events.
 PERFORM pg_advisory_xact_lock(730021,1);
 WITH eligible AS(
  SELECT i.* FROM dispatch.linehaul_reroute_item i JOIN dispatch.linehaul_reroute_revision r ON r.id=i.reroute_revision_id
   WHERE p_mode='FEED_ROUTING' AND r.environment=p_environment AND i.position>p_after AND i.xmin::TEXT IS DISTINCT FROM pg_current_xact_id_if_assigned()::TEXT
  UNION ALL SELECT i.* FROM dispatch.linehaul_reroute_item i JOIN dispatch.linehaul_reroute_revision r ON r.id=i.reroute_revision_id
   WHERE p_mode='SHIPMENT_ROUTING' AND r.environment=p_environment AND i.shipment_id=p_selector AND i.position>p_after AND i.xmin::TEXT IS DISTINCT FROM pg_current_xact_id_if_assigned()::TEXT
  UNION ALL SELECT i.* FROM dispatch.linehaul_reroute_item i JOIN dispatch.linehaul_reroute_revision r ON r.id=i.reroute_revision_id
   WHERE p_mode='EVENT_ROUTING' AND r.environment=p_environment AND i.event_id=p_selector AND i.xmin::TEXT IS DISTINCT FROM pg_current_xact_id_if_assigned()::TEXT
 ), page AS(SELECT * FROM eligible ORDER BY position LIMIT p_limit+1), numbered AS(SELECT *,row_number() OVER(ORDER BY position)n FROM page)
 SELECT coalesce(jsonb_agg(jsonb_build_object('schemaVersion','LINEHAUL_ROUTING_OCCURRENCE_1','id',x.event_id,'position',x.position,'shipmentId',x.shipment_id,'parcelIds',to_jsonb(x.parcel_ids),
  'type','LINEHAUL_REROUTE_APPROVED','occurredAt',r.approved_at,'siteCode',s.code,'tripId',x.trip_id,'rerouteRevisionId',r.id,'routeVersion',r.route_version) ORDER BY x.position) FILTER(WHERE x.n<=p_limit),'[]'::JSONB),
  count(*)>p_limit,max(x.position) FILTER(WHERE x.n<=p_limit) INTO items,more,last_position FROM numbered x
  JOIN dispatch.linehaul_reroute_revision r ON r.id=x.reroute_revision_id JOIN dispatch.carrier_site s ON s.id=r.origin_site_id;
 RETURN jsonb_build_object('items',items,'nextPosition',CASE WHEN more THEN last_position ELSE NULL END);
END $$;

CREATE OR REPLACE FUNCTION dispatch.linehaul_reroute_legacy_guard(p_actor UUID,p_site UUID,p_input JSONB,p_page BOOLEAN) RETURNS VOID
LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE trip UUID;BEGIN
 BEGIN trip:=coalesce(p_input->>'tripId',p_input#>>'{command,tripId}')::UUID;EXCEPTION WHEN invalid_text_representation THEN RETURN;END;
 -- These old projections cannot represent an approved destination. Fail before
 -- paging, never hide a diverted row as an apparently checked empty source.
 IF EXISTS(SELECT 1 FROM dispatch.linehaul_trip t JOIN dispatch.linehaul_trip_assignment a ON a.id=t.assignment_id
  WHERE t.current_reroute_revision_id IS NOT NULL AND((trip IS NOT NULL AND t.id=trip) OR(trip IS NULL AND p_page))
   AND((p_actor IS NOT NULL AND a.driver_id=p_actor) OR(p_site IS NOT NULL AND p_site IN(t.origin_site_id,t.destination_site_id,
     (SELECT r.destination_site_id FROM dispatch.linehaul_reroute_revision r WHERE r.id=t.current_reroute_revision_id)))))
 THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='23514';END IF;
END $$;


CREATE OR REPLACE FUNCTION dispatch.linehaul_occurrences_read(p_environment TEXT,p_mode TEXT,p_selector UUID,p_after BIGINT,p_limit INTEGER) RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE items JSONB;last_position BIGINT;more BOOLEAN;lifecycle BOOLEAN;BEGIN
 IF p_mode IN('FEED_ROUTING','SHIPMENT_ROUTING','EVENT_ROUTING') THEN RETURN dispatch.linehaul_reroute_occurrences(p_environment,p_mode,p_selector,p_after,p_limit);END IF;
 IF NOT identity.linehaul_source_environment_bound(p_environment) THEN RAISE EXCEPTION 'TRANSFER_UNAVAILABLE' USING ERRCODE='42501';END IF;
 IF p_mode IS NULL OR p_mode NOT IN('FEED','SHIPMENT','EVENT','FEED_LIFECYCLE','SHIPMENT_LIFECYCLE','EVENT_LIFECYCLE')
  OR p_after IS NULL OR p_after NOT BETWEEN 0 AND 9007199254740991 OR p_limit IS NULL OR p_limit NOT BETWEEN 1 AND 50
  OR (p_mode IN('FEED','FEED_LIFECYCLE') AND p_selector IS NOT NULL)
  OR (p_mode IN('SHIPMENT','EVENT','SHIPMENT_LIFECYCLE','EVENT_LIFECYCLE') AND (p_selector IS NULL OR p_selector='00000000-0000-0000-0000-000000000000'::UUID))
  OR (p_mode IN('EVENT','EVENT_LIFECYCLE') AND (p_after<>0 OR p_limit<>1)) THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 lifecycle:=p_mode IN('FEED_LIFECYCLE','SHIPMENT_LIFECYCLE','EVENT_LIFECYCLE');
 -- Separate closed branches retain indexed global/Shipment/primary-key plans.
 -- One statement snapshot includes the lookahead, never a second RC snapshot.
 WITH eligible AS (
  SELECT x.* FROM dispatch.linehaul_shipment_occurrence x WHERE p_mode IN('FEED','FEED_LIFECYCLE') AND x.environment=p_environment AND x.position>p_after
   AND x.xmin::TEXT IS DISTINCT FROM pg_current_xact_id_if_assigned()::TEXT
   AND(lifecycle OR x.event_type='HANDOVER_CONFIRMED')
  UNION ALL
  SELECT x.* FROM dispatch.linehaul_shipment_occurrence x WHERE p_mode IN('SHIPMENT','SHIPMENT_LIFECYCLE') AND x.environment=p_environment AND x.shipment_id=p_selector AND x.position>p_after
   AND x.xmin::TEXT IS DISTINCT FROM pg_current_xact_id_if_assigned()::TEXT
   AND(lifecycle OR x.event_type='HANDOVER_CONFIRMED')
  UNION ALL
  SELECT x.* FROM dispatch.linehaul_shipment_occurrence x WHERE p_mode IN('EVENT','EVENT_LIFECYCLE') AND x.environment=p_environment AND x.id=p_selector
   AND x.xmin::TEXT IS DISTINCT FROM pg_current_xact_id_if_assigned()::TEXT
   AND(lifecycle OR x.event_type='HANDOVER_CONFIRMED')
 ), bounded AS MATERIALIZED(SELECT * FROM eligible ORDER BY position LIMIT p_limit+1),
 page AS(SELECT * FROM bounded ORDER BY position LIMIT p_limit)
 SELECT coalesce(jsonb_agg((jsonb_build_object('id',e.id,'position',e.position,'shipmentId',e.shipment_id,'parcelIds',e.parcel_ids,'type',e.event_type,'occurredAt',e.occurred_at,'siteCode',e.site_code,'tripId',e.trip_id,'movementId',e.movement_id)||(CASE WHEN lifecycle THEN jsonb_build_object(
  'causeKind',CASE WHEN e.event_type='HANDOVER_CONFIRMED' THEN 'OUTBOUND_HANDOVER' WHEN e.event_type IN('DEPARTED','ARRIVED') THEN 'TRANSPORT_EVENT' ELSE 'RECEIVING_RECEIPT' END,
  'causeId',coalesce(e.transport_event_id,e.receiving_receipt_id,e.movement_id)) ELSE '{}'::JSONB END)) ORDER BY e.position),'[]'::JSONB),max(e.position),(SELECT count(*)>p_limit FROM bounded)
 INTO items,last_position,more FROM page e;
 RETURN jsonb_build_object('items',items,'nextPosition',CASE WHEN more THEN last_position END);
END $$;

CREATE OR REPLACE FUNCTION dispatch.linehaul_trip_read(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_site UUID,p_operation TEXT,p_input JSONB)
RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;m dispatch.station_manifest;s dispatch.station_manifest_seal;old dispatch.station_command_receipt;
 row RECORD;size INTEGER;after_id UUID;total BIGINT:=0;seen INTEGER:=0;last_id UUID;next_id UUID;items JSONB:='[]'::JSONB;
 key UUID;op TEXT;command JSONB;h BYTEA;route JSONB;driver JSONB;source JSONB;BEGIN
 PERFORM dispatch.linehaul_require_ops(p_actor,p_session,p_auth,p_environment,p_site,
  CASE WHEN p_operation IN('REPLAY','COMMAND','DRIVERS') THEN 'TRANSFER_PREPARE' ELSE 'TRANSFER_READ' END);
 IF p_operation NOT IN('COMMAND','REPLAY') THEN PERFORM dispatch.linehaul_reroute_legacy_guard(NULL,p_site,p_input,TRUE);END IF;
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
   total:=total+1;
   IF after_id IS NULL OR t.id>after_id THEN seen:=seen+1;IF seen<=size THEN items:=items||jsonb_build_array(dispatch.linehaul_trip_summary(t.id,t.version));last_id:=t.id;ELSE next_id:=last_id;END IF;END IF;
  END LOOP;
  RETURN jsonb_build_object('siteId',p_site,'items',items,'total',total,'nextAfter',next_id,'canPrepare',dispatch.linehaul_ops_allowed(p_actor,p_site,p_environment,'TRANSFER_PREPARE'));
 ELSIF p_operation='ELIGIBLE' THEN
  IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input) k) IS DISTINCT FROM ARRAY['after','limit']::TEXT[] THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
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

CREATE OR REPLACE FUNCTION dispatch.courier_linehaul_trip_read(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_operation TEXT,p_input JSONB)
RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;size INTEGER;after_id UUID;total BIGINT:=0;seen INTEGER:=0;last_id UUID;next_id UUID;items JSONB:='[]'::JSONB;BEGIN
 PERFORM pg_advisory_xact_lock(5279420865908921433);
 IF NOT identity.linehaul_courier_session_bound(p_actor,p_session,p_auth,p_environment) THEN RAISE EXCEPTION 'SESSION_INVALID' USING ERRCODE='42501';END IF;
 PERFORM pg_advisory_xact_lock(730021,1);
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

CREATE OR REPLACE FUNCTION dispatch.linehaul_incident_trip(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_trip UUID)
RETURNS dispatch.linehaul_trip LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;BEGIN
 PERFORM dispatch.linehaul_transport_admit(p_actor,p_session,p_auth,p_environment);
 SELECT lt.* INTO t FROM dispatch.linehaul_trip lt JOIN dispatch.linehaul_trip_assignment a ON a.id=lt.assignment_id
  WHERE lt.id=p_trip AND a.driver_id=p_actor;
 IF t.id IS NULL THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 IF dispatch.linehaul_driver(p_actor,p_environment,t.origin_site_id,t.destination_site_id) IS NULL
  OR EXISTS(SELECT 1 FROM unnest(ARRAY[t.origin_site_id,t.destination_site_id])s(id)
   WHERE NOT EXISTS(SELECT 1 FROM dispatch.operational_site_assignment g WHERE g.account_id=p_actor AND g.site_id=s.id
    AND g.permission='LINEHAUL_INCIDENT_REPORT' AND g.state='ACTIVE' AND g.effective_from<=clock_timestamp() AND g.effective_to>clock_timestamp()))
 THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 PERFORM dispatch.linehaul_reroute_legacy_guard(p_actor,NULL,jsonb_build_object('tripId',t.id),FALSE);
 RETURN t;
END $$;

CREATE OR REPLACE FUNCTION dispatch.linehaul_handover_trip(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_side TEXT,p_site UUID,p_trip UUID,p_write BOOLEAN)
RETURNS dispatch.linehaul_trip LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;BEGIN
 SELECT * INTO t FROM dispatch.linehaul_trip WHERE id=p_trip AND(p_side='COURIER' OR origin_site_id=p_site);
 IF t.id IS NULL OR(p_side='COURIER' AND NOT EXISTS(SELECT 1 FROM dispatch.linehaul_trip_assignment a WHERE a.id=t.assignment_id AND a.driver_id=p_actor))
 THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 IF p_side='COURIER' AND NOT dispatch.linehaul_handover_courier_allowed(p_actor,p_session,p_auth,p_environment,t.id,p_write)
 THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 PERFORM dispatch.linehaul_reroute_legacy_guard(p_actor,p_site,jsonb_build_object('tripId',t.id),FALSE);
 RETURN t;
END $$;

CREATE OR REPLACE FUNCTION dispatch.linehaul_transport_trip(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_trip UUID)
RETURNS dispatch.linehaul_trip LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;BEGIN
 SELECT lt.* INTO t FROM dispatch.linehaul_trip lt JOIN dispatch.linehaul_trip_assignment a ON a.id=lt.assignment_id
  WHERE lt.id=p_trip AND a.driver_id=p_actor;
 IF t.id IS NULL THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 IF NOT dispatch.linehaul_transport_allowed(p_actor,p_session,p_auth,p_environment,t.id)
 THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 PERFORM dispatch.linehaul_reroute_legacy_guard(p_actor,NULL,jsonb_build_object('tripId',t.id),FALSE);
 RETURN t;
END $$;

CREATE OR REPLACE FUNCTION dispatch.linehaul_receiving_trip(p_site UUID,p_trip UUID,p_environment TEXT)
RETURNS dispatch.linehaul_trip LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;a dispatch.linehaul_transport_event;BEGIN
 SELECT * INTO t FROM dispatch.linehaul_trip WHERE id=p_trip AND destination_site_id=p_site;
 IF t.id IS NULL THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 SELECT * INTO a FROM dispatch.linehaul_transport_event WHERE trip_id=t.id AND kind='ARRIVE';
 IF t.state NOT IN('ARRIVED','RECEIVING','RECEIVED') OR a.id IS NULL OR a.assignment_id<>t.assignment_id
  OR a.destination_site_id<>p_site OR a.seal_id<>t.seal_id OR a.environment<>p_environment
 THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 PERFORM dispatch.linehaul_handover_manifest(t.id);
 PERFORM dispatch.linehaul_reroute_legacy_guard(NULL,p_site,jsonb_build_object('tripId',t.id),FALSE);
 RETURN t;
END $$;

CREATE OR REPLACE FUNCTION dispatch.network_site_has_open_custody(p_actor UUID,p_session UUID,p_auth BIGINT,p_realm UUID,p_environment TEXT,p_code TEXT)
RETURNS BOOLEAN LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$ BEGIN
 IF NOT identity.network_actor_bound(p_actor,p_session,p_auth,p_realm,p_environment) THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 LOCK TABLE dispatch.pilot_custody IN SHARE MODE;
 RETURN EXISTS(SELECT 1 FROM dispatch.pilot_custody WHERE current_holder_kind='SITE' AND current_site_code=p_code) OR EXISTS(SELECT 1 FROM dispatch.linehaul_trip t JOIN dispatch.carrier_site s ON s.id IN(t.origin_site_id,t.destination_site_id) WHERE s.code=p_code AND t.state IN('ASSIGNED','HANDOVER_CONFIRMED','IN_TRANSIT','ARRIVED','RECEIVING')) OR EXISTS(SELECT 1 FROM dispatch.pilot_custody held JOIN dispatch.custody_movement movement ON movement.id=held.current_movement_id JOIN dispatch.carrier_site site ON site.id=movement.origin_site_id WHERE site.code=p_code AND held.current_holder_kind='COURIER' AND movement.movement_kind='STATION_DELIVERY_RELEASE' AND held.current_courier_id=movement.driver_id) OR EXISTS(SELECT 1 FROM dispatch.linehaul_trip t JOIN dispatch.linehaul_reroute_revision r ON r.id=t.current_reroute_revision_id JOIN dispatch.carrier_site s ON s.code=p_code
 WHERE t.state IN('ASSIGNED','HANDOVER_CONFIRMED','IN_TRANSIT','ARRIVED','RECEIVING') AND(s.id=r.destination_site_id OR EXISTS(
 SELECT 1 FROM dispatch.linehaul_reroute_item i CROSS JOIN LATERAL jsonb_array_elements(i.continuation)leg WHERE i.reroute_revision_id=r.id AND s.id IN((leg->>'originSiteId')::UUID,(leg->>'destinationSiteId')::UUID))));
END $$;

DO $$ DECLARE f RECORD;BEGIN
 FOR f IN SELECT p.oid::regprocedure AS signature FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname='dispatch' AND p.proname LIKE 'linehaul_reroute_%' LOOP
  EXECUTE format('REVOKE ALL ON FUNCTION %s FROM PUBLIC,"${runtimeRole}"',f.signature);
 END LOOP;
END $$;
GRANT EXECUTE ON FUNCTION dispatch.linehaul_reroute_read(UUID,UUID,BIGINT,TEXT,UUID,TEXT,JSONB),dispatch.linehaul_reroute_command(UUID,UUID,BIGINT,TEXT,UUID,UUID,TEXT,JSONB) TO "${runtimeRole}";
