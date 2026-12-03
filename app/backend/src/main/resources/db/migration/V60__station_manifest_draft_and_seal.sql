-- NAM-M2-DISPATCH-EXECUTE-LOCAL-20261203: two exact narrow runtime EXECUTEs only.
-- V59 and every earlier migration are immutable. No departure/custody/payment writer.
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner) FROM pg_namespace WHERE nspname='dispatch'));END $$;

ALTER TABLE dispatch.station_command_receipt DROP CONSTRAINT station_command_receipt_operation_check;
ALTER TABLE dispatch.station_command_receipt DROP CONSTRAINT station_command_receipt_permission_check;
ALTER TABLE dispatch.station_command_receipt ADD CONSTRAINT station_command_operation_permission CHECK(
 (operation='SORT_CONFIRM' AND permission='STATION_SORT_WRITE') OR
 (operation IN('MANIFEST_CREATE','MANIFEST_REPLACE') AND permission='STATION_MANIFEST_WRITE') OR
 (operation='MANIFEST_SEAL' AND permission='STATION_MANIFEST_SEAL'));

CREATE TABLE dispatch.station_manifest (
 id UUID PRIMARY KEY,site_id UUID NOT NULL REFERENCES dispatch.carrier_site(id),
 code TEXT NOT NULL UNIQUE,version BIGINT NOT NULL CHECK(version>0),state TEXT NOT NULL CHECK(state IN('DRAFT','SEALED')),
 route JSONB NOT NULL CHECK(jsonb_typeof(route)='object'),revision_id UUID NOT NULL,
 created_by UUID NOT NULL,created_at TIMESTAMPTZ NOT NULL,updated_by UUID NOT NULL,updated_at TIMESTAMPTZ NOT NULL,
 UNIQUE(id,site_id),CHECK(code='AP-M-'||replace(id::TEXT,'-',''))
);
CREATE INDEX station_manifest_site_state ON dispatch.station_manifest(site_id,state,id);
CREATE TABLE dispatch.station_manifest_revision (
 id UUID PRIMARY KEY,manifest_id UUID NOT NULL REFERENCES dispatch.station_manifest(id),
 site_id UUID NOT NULL,version BIGINT NOT NULL CHECK(version>0),state TEXT NOT NULL CHECK(state IN('DRAFT','SEALED')),
 route JSONB NOT NULL CHECK(jsonb_typeof(route)='object'),actor_id UUID NOT NULL,operation_key UUID NOT NULL,recorded_at TIMESTAMPTZ NOT NULL,
 UNIQUE(manifest_id,version),UNIQUE(id,manifest_id,version),
 FOREIGN KEY(manifest_id,site_id) REFERENCES dispatch.station_manifest(id,site_id),
 FOREIGN KEY(actor_id,site_id,operation_key) REFERENCES dispatch.station_command_receipt(actor_id,site_id,operation_key) DEFERRABLE INITIALLY DEFERRED
);
ALTER TABLE dispatch.station_manifest ADD CONSTRAINT station_manifest_current_revision
 FOREIGN KEY(revision_id,id,version) REFERENCES dispatch.station_manifest_revision(id,manifest_id,version) DEFERRABLE INITIALLY DEFERRED;
CREATE TABLE dispatch.station_manifest_item (
 revision_id UUID NOT NULL REFERENCES dispatch.station_manifest_revision(id),parcel_id UUID NOT NULL REFERENCES dispatch.pilot_custody(parcel_id),
 shipment_id UUID NOT NULL,decision_id UUID NOT NULL,decision_version BIGINT NOT NULL CHECK(decision_version>0),
 handling_version BIGINT NOT NULL CHECK(handling_version=1),PRIMARY KEY(revision_id,parcel_id),
 FOREIGN KEY(decision_id,parcel_id,decision_version) REFERENCES dispatch.station_sort_decision(id,parcel_id,version)
);
CREATE TABLE dispatch.station_manifest_seal (
 id UUID PRIMARY KEY,manifest_id UUID NOT NULL UNIQUE,revision_id UUID NOT NULL,manifest_version BIGINT NOT NULL,
 site_id UUID NOT NULL,actor_id UUID NOT NULL,operation_key UUID NOT NULL,sealed_at TIMESTAMPTZ NOT NULL,
 FOREIGN KEY(revision_id,manifest_id,manifest_version) REFERENCES dispatch.station_manifest_revision(id,manifest_id,version),
 FOREIGN KEY(manifest_id,site_id) REFERENCES dispatch.station_manifest(id,site_id),
 FOREIGN KEY(actor_id,site_id,operation_key) REFERENCES dispatch.station_command_receipt(actor_id,site_id,operation_key) DEFERRABLE INITIALLY DEFERRED
);
ALTER TABLE dispatch.station_parcel_allocation ADD CONSTRAINT station_allocation_manifest
 FOREIGN KEY(manifest_id,site_id) REFERENCES dispatch.station_manifest(id,site_id);
REVOKE ALL ON dispatch.station_manifest,dispatch.station_manifest_revision,dispatch.station_manifest_item,dispatch.station_manifest_seal FROM PUBLIC,"${runtimeRole}";

CREATE FUNCTION dispatch.station_manifest_route(p_site UUID,p_environment TEXT,p_ref JSONB) RETURNS JSONB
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
 WHERE l.from_site_id=p_site AND os.type='STATION' AND ds.type IN('STATION','HUB')
  AND l.link_id=(p_ref->>'linkId')::UUID AND l.version=(p_ref->>'linkVersion')::BIGINT
  AND ds.id=(p_ref->>'destinationSiteId')::UUID AND d.version=(p_ref->>'destinationSiteVersion')::BIGINT
  AND o.version=(p_ref->>'originSiteVersion')::BIGINT AND l.area_code=o.area_code AND l.drop_off_code=os.code
  AND o.environment=p_environment AND d.environment=p_environment AND o.provenance='SIMULATION' AND d.provenance='SIMULATION'
  AND o.state='ACTIVE' AND d.state='ACTIVE' AND 'SITE_READ'=ANY(o.capabilities) AND 'STATION_INTAKE'=ANY(o.capabilities) AND 'SITE_READ'=ANY(d.capabilities)
  AND l.effective_from<=stamp AND(l.effective_to IS NULL OR l.effective_to>stamp)
  AND o.effective_from<=stamp AND(o.effective_to IS NULL OR o.effective_to>stamp)
  AND d.effective_from<=stamp AND(d.effective_to IS NULL OR d.effective_to>stamp)
  AND l.version=(SELECT max(x.version) FROM dispatch.carrier_site_link x WHERE x.link_id=l.link_id AND x.effective_from<=stamp)
  AND o.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x WHERE x.site_id=o.site_id AND x.effective_from<=stamp)
  AND d.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x WHERE x.site_id=d.site_id AND x.effective_from<=stamp);
 IF route IS NULL THEN RAISE EXCEPTION 'ROUTE_STALE' USING ERRCODE='23514';END IF;RETURN route;
END $$;

CREATE FUNCTION dispatch.station_manifest_reference(p_route JSONB) RETURNS JSONB LANGUAGE sql SET search_path=pg_catalog AS $$
 SELECT jsonb_build_object('destinationSiteId',p_route->'destinationSiteId','destinationSiteVersion',p_route->'destinationSiteVersion',
  'originSiteVersion',p_route->'originSiteVersion','linkId',p_route->'linkId','linkVersion',p_route->'linkVersion')
$$;
CREATE FUNCTION dispatch.station_manifest_same_route(p_left JSONB,p_right JSONB) RETURNS BOOLEAN LANGUAGE sql SET search_path=pg_catalog AS $$
 SELECT coalesce(jsonb_typeof(p_left)='object' AND jsonb_typeof(p_right)='object'
  AND p_left-ARRAY['effectiveFrom','effectiveTo']=p_right-ARRAY['effectiveFrom','effectiveTo']
  AND(p_left->>'effectiveFrom')::TIMESTAMPTZ IS NOT DISTINCT FROM(p_right->>'effectiveFrom')::TIMESTAMPTZ
  AND(p_left->>'effectiveTo')::TIMESTAMPTZ IS NOT DISTINCT FROM(p_right->>'effectiveTo')::TIMESTAMPTZ,FALSE)
$$;
CREATE FUNCTION dispatch.station_manifest_items(p_revision UUID) RETURNS JSONB LANGUAGE sql SET search_path=pg_catalog AS $$
 SELECT coalesce(jsonb_agg(jsonb_build_object('parcelId',parcel_id,'shipmentId',shipment_id,'decisionId',decision_id,
  'decisionVersion',decision_version,'handlingVersion',handling_version) ORDER BY parcel_id),'[]'::JSONB)
 FROM dispatch.station_manifest_item WHERE revision_id=p_revision
$$;
CREATE FUNCTION dispatch.station_manifest_json(p_manifest UUID,p_revision UUID) RETURNS JSONB LANGUAGE sql SET search_path=pg_catalog AS $$
 SELECT jsonb_build_object('id',m.id,'code',m.code,'siteId',m.site_id,'version',r.version,'state',r.state,'route',r.route,
  'items',dispatch.station_manifest_items(r.id),'createdBy',m.created_by,'createdAt',m.created_at,'updatedBy',r.actor_id,'updatedAt',r.recorded_at,
  'seal',(SELECT jsonb_build_object('id',s.id,'operationId',s.operation_key,'actorId',s.actor_id,'sealedAt',s.sealed_at,'manifestVersion',s.manifest_version)
    FROM dispatch.station_manifest_seal s WHERE s.manifest_id=m.id AND s.revision_id=r.id),'provenance','LOCAL_TEST')
 FROM dispatch.station_manifest m JOIN dispatch.station_manifest_revision r ON r.manifest_id=m.id WHERE m.id=p_manifest AND r.id=p_revision
$$;

CREATE FUNCTION dispatch.station_require_manifest_items(p_site UUID,p_environment TEXT,p_route JSONB,p_items JSONB,p_facts JSONB)
RETURNS VOID LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE item JSONB;v_facts JSONB;BEGIN
 IF p_items IS NULL OR jsonb_typeof(p_items)<>'array' OR jsonb_array_length(p_items)>200 OR p_facts IS NULL
  OR jsonb_typeof(p_facts)<>'array' OR jsonb_array_length(p_facts)<>jsonb_array_length(p_items)
  OR(SELECT count(DISTINCT value->>'parcelId') FROM jsonb_array_elements(p_items))<>jsonb_array_length(p_items)
  OR(SELECT count(DISTINCT value->>'parcelId') FROM jsonb_array_elements(p_facts))<>jsonb_array_length(p_facts) THEN
  RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 FOR item IN SELECT value FROM jsonb_array_elements(p_items) LOOP
  IF jsonb_typeof(item)<>'object' OR(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(item) k)
   IS DISTINCT FROM ARRAY['decisionId','decisionVersion','handlingVersion','parcelId']::TEXT[] THEN
   RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  SELECT value INTO v_facts FROM jsonb_array_elements(p_facts) WHERE value->>'parcelId'=item->>'parcelId';
  IF v_facts IS NULL OR v_facts->'route' IS DISTINCT FROM p_route THEN RAISE EXCEPTION 'ROUTE_STALE' USING ERRCODE='23514';END IF;
  PERFORM dispatch.station_require_sort_facts(p_site,p_environment,v_facts);
  IF NOT EXISTS(SELECT 1 FROM dispatch.station_sort_current c JOIN dispatch.station_sort_decision d ON d.id=c.decision_id
    WHERE c.parcel_id=(item->>'parcelId')::UUID AND c.decision_id=(item->>'decisionId')::UUID
     AND c.version=(item->>'decisionVersion')::BIGINT AND d.handling_version=(item->>'handlingVersion')::BIGINT
     AND d.site_id=p_site AND d.facts-'coverage'=v_facts-'coverage') THEN RAISE EXCEPTION 'PRECONDITION_STALE' USING ERRCODE='23514';END IF;
 END LOOP;
END $$;

CREATE FUNCTION dispatch.station_manifest_read(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_site UUID,p_operation TEXT,p_input JSONB)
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
   WHERE d.site_id=p_site AND dispatch.station_manifest_same_route(d.facts->'route',route) AND(parcel IS NULL OR c.parcel_id=parcel)
    AND(a.parcel_id IS NULL OR(a.manifest_id=editable AND a.state='DRAFT'));
  FOR row IN SELECT c.parcel_id,d.shipment_id,d.id,d.version,d.handling_version FROM dispatch.station_sort_current c
   JOIN dispatch.station_sort_decision d ON d.id=c.decision_id LEFT JOIN dispatch.station_parcel_allocation a ON a.parcel_id=c.parcel_id
   WHERE d.site_id=p_site AND dispatch.station_manifest_same_route(d.facts->'route',route) AND(parcel IS NULL OR c.parcel_id=parcel)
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

CREATE FUNCTION dispatch.station_manifest_command(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_site UUID,p_key UUID,p_request UUID,p_operation TEXT,p_command JSONB,p_facts JSONB)
RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
<<manifest_write>>
DECLARE m dispatch.station_manifest;old dispatch.station_command_receipt;route JSONB;selection JSONB;fact JSONB;
 target UUID;revision UUID:=gen_random_uuid();audit UUID:=gen_random_uuid();stamp TIMESTAMPTZ;expected BIGINT;version BIGINT;
 h BYTEA;result JSONB;permission TEXT;state TEXT;BEGIN
 IF p_operation IS NULL OR p_operation NOT IN('CREATE','REPLACE','SEAL') THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 permission:=CASE WHEN p_operation='SEAL' THEN 'STATION_MANIFEST_SEAL' ELSE 'STATION_MANIFEST_WRITE' END;
 PERFORM dispatch.station_require_authority(p_actor,p_session,p_auth,p_environment,p_site,permission);
 IF p_key IS NULL OR p_key='00000000-0000-0000-0000-000000000000' OR p_request IS NULL OR p_command IS NULL OR jsonb_typeof(p_command)<>'object'
  OR(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_command) k) IS DISTINCT FROM ARRAY['expectedVersion','items','manifestId','route']::TEXT[] THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 h:=sha256(convert_to(jsonb_build_array('STATION_MANIFEST_V1',p_actor,p_site,p_operation,p_command)::TEXT,'UTF8'));
 SELECT * INTO old FROM dispatch.station_command_receipt WHERE actor_id=p_actor AND site_id=p_site AND operation_key=p_key;
 IF FOUND THEN IF old.operation<>'MANIFEST_'||p_operation OR old.input_digest<>h THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514';END IF;RETURN jsonb_set(old.result,'{receipt,replayed}','true'::JSONB);END IF;
 IF p_facts IS NULL OR jsonb_typeof(p_facts)<>'object' OR(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_facts) k) IS DISTINCT FROM ARRAY['coverage','items','route']::TEXT[] THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 PERFORM dispatch.station_require_coverage_window(p_facts->'coverage');
 IF EXISTS(SELECT 1 FROM jsonb_array_elements(p_facts->'items') i WHERE i->'coverage' IS DISTINCT FROM p_facts->'coverage') THEN RAISE EXCEPTION 'ROUTE_STALE' USING ERRCODE='23514';END IF;
 route:=dispatch.station_manifest_route(p_site,p_environment,p_command->'route');
 IF NOT dispatch.station_manifest_same_route(p_facts->'route',route) THEN RAISE EXCEPTION 'ROUTE_STALE' USING ERRCODE='23514';END IF;
 route:=p_facts->'route';
 expected:=(p_command->>'expectedVersion')::BIGINT;target:=(p_command->>'manifestId')::UUID;
 IF expected IS NULL OR expected<0 OR expected=9223372036854775807 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 IF p_operation='CREATE' THEN
  IF target IS NOT NULL OR expected<>0 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;target:=gen_random_uuid();
 ELSE
  SELECT * INTO m FROM dispatch.station_manifest WHERE id=target AND site_id=p_site FOR UPDATE;
  IF NOT FOUND THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
  IF m.version<>expected THEN RAISE EXCEPTION 'PRECONDITION_STALE' USING ERRCODE='23514';END IF;
  IF m.state<>'DRAFT' THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
  IF m.route IS DISTINCT FROM route THEN RAISE EXCEPTION 'ROUTE_STALE' USING ERRCODE='23514';END IF;
 END IF;
 PERFORM dispatch.station_require_manifest_items(p_site,p_environment,route,p_command->'items',p_facts->'items');
 IF p_operation='SEAL' THEN
  IF jsonb_array_length(p_command->'items')=0 OR (SELECT coalesce(jsonb_agg(jsonb_build_object('parcelId',i.parcel_id,'decisionId',i.decision_id,'decisionVersion',i.decision_version,'handlingVersion',i.handling_version) ORDER BY i.parcel_id),'[]'::JSONB) FROM dispatch.station_manifest_item i WHERE i.revision_id=m.revision_id)
   IS DISTINCT FROM(SELECT coalesce(jsonb_agg(value ORDER BY(value->>'parcelId')::UUID),'[]'::JSONB) FROM jsonb_array_elements(p_command->'items')) THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 END IF;
 FOR selection IN SELECT value FROM jsonb_array_elements(p_command->'items') ORDER BY(value->>'parcelId')::UUID LOOP
  PERFORM 1 FROM dispatch.pilot_custody WHERE parcel_id=(selection->>'parcelId')::UUID FOR UPDATE;
  IF EXISTS(SELECT 1 FROM dispatch.station_parcel_allocation a WHERE a.parcel_id=(selection->>'parcelId')::UUID
   AND(a.manifest_id<>target OR a.state<>'DRAFT' OR a.decision_id<>(selection->>'decisionId')::UUID OR a.decision_version<>(selection->>'decisionVersion')::BIGINT)) THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
  IF p_operation='SEAL' AND NOT EXISTS(SELECT 1 FROM dispatch.station_parcel_allocation a WHERE a.parcel_id=(selection->>'parcelId')::UUID AND a.manifest_id=target AND a.state='DRAFT') THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 END LOOP;
 stamp:=clock_timestamp();version:=expected+1;state:=CASE WHEN p_operation='SEAL' THEN 'SEALED' ELSE 'DRAFT' END;
 IF p_operation='CREATE' THEN
  INSERT INTO dispatch.station_manifest VALUES(target,p_site,'AP-M-'||replace(target::TEXT,'-',''),version,state,route,revision,p_actor,stamp,p_actor,stamp);
 ELSE UPDATE dispatch.station_manifest SET version=manifest_write.version,state=manifest_write.state,revision_id=revision,updated_by=p_actor,updated_at=stamp WHERE id=target;END IF;
 INSERT INTO dispatch.station_manifest_revision VALUES(revision,target,p_site,version,state,route,p_actor,p_key,stamp);
 FOR selection IN SELECT value FROM jsonb_array_elements(p_command->'items') LOOP
  SELECT value INTO fact FROM jsonb_array_elements(p_facts->'items') WHERE value->>'parcelId'=selection->>'parcelId';
  INSERT INTO dispatch.station_manifest_item VALUES(revision,(selection->>'parcelId')::UUID,(fact->>'shipmentId')::UUID,(selection->>'decisionId')::UUID,(selection->>'decisionVersion')::BIGINT,(selection->>'handlingVersion')::BIGINT);
 END LOOP;
 DELETE FROM dispatch.station_parcel_allocation a WHERE a.manifest_id=target AND a.state='DRAFT'
  AND NOT EXISTS(SELECT 1 FROM jsonb_array_elements(p_command->'items') i WHERE(i->>'parcelId')::UUID=a.parcel_id);
 INSERT INTO dispatch.station_parcel_allocation(parcel_id,manifest_id,site_id,decision_id,decision_version,state)
  SELECT i.parcel_id,target,p_site,i.decision_id,i.decision_version,manifest_write.state FROM dispatch.station_manifest_item i WHERE i.revision_id=revision
  ON CONFLICT(parcel_id) DO UPDATE SET state=excluded.state WHERE station_parcel_allocation.manifest_id=target AND station_parcel_allocation.state='DRAFT';
 IF p_operation='SEAL' THEN INSERT INTO dispatch.station_manifest_seal VALUES(gen_random_uuid(),target,revision,version,p_site,p_actor,p_key,stamp);END IF;
 result:=jsonb_build_object('manifest',dispatch.station_manifest_json(target,revision),'receipt',jsonb_build_object('operationId',p_key,'targetId',target,'operation','MANIFEST_'||p_operation,'committedVersion',version,'outcome','COMMITTED','replayed',FALSE));
 INSERT INTO dispatch.station_command_receipt VALUES(p_actor,p_site,p_key,p_session,p_auth,p_request,p_environment,'MANIFEST_'||p_operation,permission,h,target,version,result,p_facts,audit,stamp);
 INSERT INTO dispatch.station_command_audit VALUES(audit,p_actor,p_site,p_key,p_session,p_auth,p_request,'MANIFEST_'||p_operation,target,version,h,stamp);
 RETURN result;
END $$;

CREATE FUNCTION dispatch.guard_station_manifest_current() RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$ BEGIN
 IF TG_OP='DELETE' OR OLD.state='SEALED' THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 IF NEW.version<>OLD.version+1 OR ROW(NEW.id,NEW.site_id,NEW.code,NEW.route,NEW.created_by,NEW.created_at)
  IS DISTINCT FROM ROW(OLD.id,OLD.site_id,OLD.code,OLD.route,OLD.created_by,OLD.created_at) THEN RAISE EXCEPTION 'MANIFEST_REVISION_REQUIRED' USING ERRCODE='23514';END IF;RETURN NEW;
END $$;
CREATE TRIGGER station_manifest_current_guard BEFORE UPDATE OR DELETE ON dispatch.station_manifest FOR EACH ROW EXECUTE FUNCTION dispatch.guard_station_manifest_current();
CREATE TRIGGER station_manifest_revision_immutable BEFORE UPDATE OR DELETE ON dispatch.station_manifest_revision FOR EACH ROW EXECUTE FUNCTION dispatch.guard_station_immutable();
CREATE TRIGGER station_manifest_item_immutable BEFORE UPDATE OR DELETE ON dispatch.station_manifest_item FOR EACH ROW EXECUTE FUNCTION dispatch.guard_station_immutable();
CREATE TRIGGER station_manifest_seal_immutable BEFORE UPDATE OR DELETE ON dispatch.station_manifest_seal FOR EACH ROW EXECUTE FUNCTION dispatch.guard_station_immutable();

CREATE OR REPLACE FUNCTION dispatch.check_station_command_completion() RETURNS TRIGGER LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE m dispatch.station_manifest;r dispatch.station_manifest_revision;items JSONB;ref JSONB;BEGIN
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
REVOKE ALL ON FUNCTION dispatch.station_manifest_route(UUID,TEXT,JSONB),dispatch.station_manifest_reference(JSONB),dispatch.station_manifest_same_route(JSONB,JSONB),
 dispatch.station_manifest_items(UUID),dispatch.station_manifest_json(UUID,UUID),dispatch.station_require_manifest_items(UUID,TEXT,JSONB,JSONB,JSONB),
 dispatch.guard_station_manifest_current(),dispatch.station_manifest_read(UUID,UUID,BIGINT,TEXT,UUID,TEXT,JSONB),
 dispatch.station_manifest_command(UUID,UUID,BIGINT,TEXT,UUID,UUID,UUID,TEXT,JSONB,JSONB) FROM PUBLIC,"${runtimeRole}";
GRANT EXECUTE ON FUNCTION dispatch.station_manifest_read(UUID,UUID,BIGINT,TEXT,UUID,TEXT,JSONB),
 dispatch.station_manifest_command(UUID,UUID,BIGINT,TEXT,UUID,UUID,UUID,TEXT,JSONB,JSONB) TO "${runtimeRole}";
