-- Accepted actual reroute: current destination Receiving through existing entrypoints.
-- Same versioned physical engine, exact partial custody and immutable arrival/receipt facts.
DO $$ DECLARE owner_name NAME;BEGIN
 SELECT pg_get_userbyid(nspowner)INTO owner_name FROM pg_namespace WHERE nspname='dispatch';
 IF NOT EXISTS(SELECT 1 FROM pg_roles WHERE rolname=owner_name AND NOT rolcanlogin AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
 OR pg_has_role('${runtimeRole}',owner_name,'MEMBER')THEN RAISE EXCEPTION 'LINEHAUL_NOLOGIN_OWNER_REQUIRED' USING ERRCODE='42501';END IF;
END $$;
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner)FROM pg_namespace WHERE nspname='dispatch'));END $$;


CREATE FUNCTION dispatch.linehaul_receiving_trip_versioned(p_site UUID,p_trip UUID,p_environment TEXT,p_routed BOOLEAN)
RETURNS dispatch.linehaul_trip LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;a dispatch.linehaul_transport_event;BEGIN
 SELECT * INTO t FROM dispatch.linehaul_trip WHERE id=p_trip AND(CASE WHEN p_routed THEN dispatch.linehaul_handover_effective_destination(id)ELSE destination_site_id END)=p_site;
 IF t.id IS NULL THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 SELECT * INTO a FROM dispatch.linehaul_transport_event WHERE trip_id=t.id AND kind='ARRIVE';
 IF t.state NOT IN('ARRIVED','RECEIVING','RECEIVED') OR a.id IS NULL OR a.assignment_id<>t.assignment_id
  OR a.destination_site_id<>p_site OR a.seal_id<>t.seal_id OR a.environment<>p_environment
 THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 PERFORM dispatch.linehaul_handover_manifest(t.id);
 IF p_routed THEN PERFORM dispatch.linehaul_transport_source_versioned(t.id,p_environment,TRUE);ELSE PERFORM dispatch.linehaul_reroute_legacy_guard(NULL,p_site,jsonb_build_object('tripId',t.id),FALSE);END IF;
 RETURN t;
END $$;

CREATE FUNCTION dispatch.linehaul_receiving_workspace_versioned(p_trip UUID,p_version BIGINT,p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_routed BOOLEAN)
RETURNS JSONB LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;trip JSONB;arrival UUID;scans JSONB;receipts JSONB;held UUID[];reconciliation JSONB;can_confirm BOOLEAN;BEGIN
 SELECT * INTO t FROM dispatch.linehaul_trip WHERE id=p_trip;
 SELECT e.id INTO arrival FROM dispatch.linehaul_transport_event e WHERE e.trip_id=t.id AND e.kind='ARRIVE' AND e.trip_version<=p_version;
 IF t.id IS NULL OR arrival IS NULL THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 trip:=dispatch.linehaul_lifecycle_trip_json(t.id,p_version);
 -- Live unconfirmed observations are this native caller's own. Immutable Parcel
 -- scans referenced by completed receipts remain available for history validation;
 -- another actor's unfinished seal/scan cannot become this actor's confirmation.
 SELECT coalesce(jsonb_agg(jsonb_build_object('id',s.id,'kind',s.kind,'value',s.scan_value,'classification',s.classification,
  'parcelId',s.parcel_id,'observedAt',s.observed_at) ORDER BY s.observed_at,s.id),'[]'::JSONB) INTO scans
  FROM dispatch.linehaul_receiving_scan s WHERE s.trip_id=t.id AND s.trip_version<=p_version
   AND((s.actor_id=p_actor AND s.session_id=p_session AND s.security_version=p_auth)
    OR EXISTS(SELECT 1 FROM dispatch.linehaul_receiving_item i JOIN dispatch.linehaul_receiving_receipt r ON r.id=i.receipt_id
     WHERE i.scan_id=s.id AND r.trip_version<=p_version));
 SELECT coalesce(jsonb_agg(jsonb_build_object('id',r.id,'movementId',r.movement_id,'arrivalId',r.arrival_id,'tripVersion',r.trip_version,
  'items',(SELECT jsonb_agg(jsonb_build_object('parcelId',i.parcel_id,'shipmentId',i.shipment_id,'scanId',i.scan_id,
   'previousCustodyVersion',i.previous_version,'currentCustodyVersion',i.current_version) ORDER BY i.parcel_id)
   FROM dispatch.linehaul_receiving_item i WHERE i.receipt_id=r.id),'confirmedAt',r.confirmed_at) ORDER BY r.trip_version),'[]'::JSONB)
  INTO receipts FROM dispatch.linehaul_receiving_receipt r WHERE r.trip_id=t.id AND r.trip_version<=p_version;
 SELECT coalesce(array_agg(i.parcel_id ORDER BY i.parcel_id),'{}'::UUID[]) INTO held
  FROM dispatch.linehaul_receiving_item i JOIN dispatch.linehaul_receiving_receipt r ON r.id=i.receipt_id
  JOIN dispatch.carrier_site site ON site.id=(CASE WHEN p_routed THEN dispatch.linehaul_handover_effective_destination(t.id)ELSE t.destination_site_id END)
  JOIN dispatch.pilot_custody c ON c.parcel_id=i.parcel_id AND c.shipment_id=i.shipment_id
   AND c.current_holder_kind='SITE' AND c.current_site_code=site.code AND c.current_courier_id IS NULL
   AND c.current_movement_id=i.movement_id AND c.custody_version=i.current_version
  WHERE r.trip_id=t.id AND r.trip_version<=p_version;
 reconciliation:=dispatch.linehaul_receiving_reconciliation(t.id,p_actor,p_session,p_auth);
 can_confirm:=trip->>'state' IN('ARRIVED','RECEIVING') AND(reconciliation->>'sealVerified')::BOOLEAN
  AND jsonb_array_length(reconciliation->'validScannedParcelIds')>0
  AND dispatch.linehaul_receiving_remaining(t.id)<@dispatch.linehaul_transport_held(t.id)
  AND dispatch.linehaul_receiving_allowed(p_actor,(CASE WHEN p_routed THEN dispatch.linehaul_handover_effective_destination(t.id)ELSE t.destination_site_id END),p_environment,'RECEIVING_CONFIRM');
 RETURN jsonb_build_object('schemaVersion','LINEHAUL_RECEIVING_1','destinationSiteId',(CASE WHEN p_routed THEN dispatch.linehaul_handover_effective_destination(t.id)ELSE t.destination_site_id END),'trip',trip,
  'arrival',dispatch.linehaul_transport_event_json(arrival),'scans',scans,'reconciliation',reconciliation,
  'receivingReceipts',receipts,'destinationHeldParcelIds',to_jsonb(held),'canConfirm',can_confirm)||CASE WHEN p_routed THEN jsonb_build_object('schemaVersion','LINEHAUL_RECEIVING_ROUTING_2','effectiveRoute',dispatch.linehaul_reroute_effective_json(t.id,p_version),'arrivalRoute',dispatch.linehaul_reroute_effective_json(t.id,(SELECT e.trip_version FROM dispatch.linehaul_transport_event e WHERE e.id=arrival)))ELSE '{}'::JSONB END;
END $$;

CREATE FUNCTION dispatch.linehaul_validate_receiving_command_versioned(p_operation TEXT,p_input JSONB,p_routed BOOLEAN)
RETURNS VOID LANGUAGE plpgsql SET search_path=pg_catalog AS $$ BEGIN
 PERFORM dispatch.linehaul_validate_receiving_command(p_operation,CASE WHEN p_routed THEN p_input-'routing'ELSE p_input END);
 IF p_routed THEN
  IF(SELECT array_agg(k ORDER BY k)FROM jsonb_object_keys(p_input)k)IS DISTINCT FROM ARRAY['damagedParcelIds','expectedVersion','routing','scan','scanIds','tripId']::TEXT[]THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  PERFORM dispatch.linehaul_validate_transport_versioned('ARRIVE',jsonb_build_object('tripId',p_input->'tripId','expectedVersion',p_input->'expectedVersion','routing',p_input->'routing'),TRUE);
 END IF;
END $$;

CREATE FUNCTION dispatch.linehaul_receiving_record_cases_versioned(p_trip UUID,p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_request UUID,p_key UUID,p_stamp TIMESTAMPTZ,p_damaged UUID[],p_reconcile BOOLEAN,p_routed BOOLEAN)
RETURNS VOID LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;arrival UUID;reconciliation JSONB;item RECORD;expected UUID[];BEGIN
 SELECT * INTO t FROM dispatch.linehaul_trip WHERE id=p_trip;
 SELECT e.id INTO arrival FROM dispatch.linehaul_transport_event e WHERE e.trip_id=t.id AND e.kind='ARRIVE';
 SELECT array_agg(i.parcel_id ORDER BY i.parcel_id) INTO expected FROM dispatch.station_manifest m JOIN dispatch.station_manifest_item i ON i.revision_id=m.revision_id WHERE m.id=t.manifest_id;
 FOR item IN SELECT s.* FROM dispatch.linehaul_receiving_scan s WHERE s.trip_id=t.id AND s.actor_id=p_actor AND s.session_id=p_session AND s.security_version=p_auth
  AND s.classification IN('EXTRA','SEAL_MISMATCH') ORDER BY s.observed_at,s.id LOOP
  IF item.classification='EXTRA' THEN
   INSERT INTO dispatch.linehaul_receiving_discrepancy VALUES(gen_random_uuid(),t.id,arrival,(CASE WHEN p_routed THEN dispatch.linehaul_handover_effective_destination(t.id)ELSE t.destination_site_id END),NULL,'EXTRA',NULL,NULL,item.scan_value,expected,
    'OPEN',p_actor,p_session,p_auth,p_request,p_environment,p_key,p_stamp,CASE WHEN p_routed THEN t.current_reroute_revision_id END)
    ON CONFLICT(trip_id,extra_locator) WHERE kind='EXTRA' DO NOTHING;
  ELSE
   INSERT INTO dispatch.linehaul_receiving_discrepancy VALUES(gen_random_uuid(),t.id,arrival,(CASE WHEN p_routed THEN dispatch.linehaul_handover_effective_destination(t.id)ELSE t.destination_site_id END),NULL,'SEAL_MISMATCH',NULL,NULL,NULL,expected,
    'OPEN',p_actor,p_session,p_auth,p_request,p_environment,p_key,p_stamp,CASE WHEN p_routed THEN t.current_reroute_revision_id END)
    ON CONFLICT(trip_id) WHERE kind='SEAL_MISMATCH' DO NOTHING;
  END IF;
 END LOOP;
 IF NOT p_reconcile THEN RETURN;END IF;
 FOR item IN SELECT i.parcel_id,i.shipment_id FROM dispatch.station_manifest m JOIN dispatch.station_manifest_item i ON i.revision_id=m.revision_id
  WHERE m.id=t.manifest_id AND i.parcel_id=ANY(coalesce(p_damaged,'{}'::UUID[])) ORDER BY i.parcel_id LOOP
  INSERT INTO dispatch.linehaul_receiving_discrepancy VALUES(gen_random_uuid(),t.id,arrival,(CASE WHEN p_routed THEN dispatch.linehaul_handover_effective_destination(t.id)ELSE t.destination_site_id END),NULL,'DAMAGED',item.parcel_id,item.shipment_id,NULL,ARRAY[item.parcel_id],
   'OPEN',p_actor,p_session,p_auth,p_request,p_environment,p_key,p_stamp,CASE WHEN p_routed THEN t.current_reroute_revision_id END)
   ON CONFLICT(trip_id,kind,parcel_id) WHERE kind IN('MISSING','DAMAGED') DO NOTHING;
 END LOOP;
 reconciliation:=dispatch.linehaul_receiving_reconciliation(t.id,p_actor,p_session,p_auth);
 FOR item IN SELECT i.parcel_id,i.shipment_id FROM dispatch.station_manifest m JOIN dispatch.station_manifest_item i ON i.revision_id=m.revision_id
  WHERE m.id=t.manifest_id AND EXISTS(SELECT 1 FROM jsonb_array_elements_text(reconciliation->'missingParcelIds')missing WHERE missing::UUID=i.parcel_id) ORDER BY i.parcel_id LOOP
  INSERT INTO dispatch.linehaul_receiving_discrepancy VALUES(gen_random_uuid(),t.id,arrival,(CASE WHEN p_routed THEN dispatch.linehaul_handover_effective_destination(t.id)ELSE t.destination_site_id END),NULL,'MISSING',item.parcel_id,item.shipment_id,NULL,ARRAY[item.parcel_id],
   'OPEN',p_actor,p_session,p_auth,p_request,p_environment,p_key,p_stamp,CASE WHEN p_routed THEN t.current_reroute_revision_id END)
   ON CONFLICT(trip_id,kind,parcel_id) WHERE kind IN('MISSING','DAMAGED') DO NOTHING;
 END LOOP;
END $$;

CREATE FUNCTION dispatch.linehaul_receiving_command_versioned(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_site UUID,p_key UUID,p_request UUID,p_operation TEXT,p_input JSONB,p_routed BOOLEAN)
RETURNS JSONB LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;m dispatch.station_manifest;a dispatch.linehaul_trip_assignment;
 arrival dispatch.linehaul_transport_event;handover dispatch.custody_movement;v_site_code TEXT;
 remaining UUID[];scans UUID[];damaged UUID[];accepted UUID[];reconciliation JSONB;replay JSONB;
 scan_id UUID;receiving_id UUID;movement UUID;revision UUID;parcel UUID;shipment UUID;
 v_scan_kind TEXT;v_scan_value TEXT;v_scan_classification TEXT;stamp TIMESTAMPTZ;version BIGINT;result JSONB;
 audit UUID:=gen_random_uuid();hash BYTEA;position BIGINT;item RECORD;BEGIN
 PERFORM dispatch.linehaul_receiving_admit(p_actor,p_session,p_auth,p_environment,p_site,TRUE);
 IF p_key IS NULL OR p_key='00000000-0000-0000-0000-000000000000' OR p_request IS NULL OR p_request='00000000-0000-0000-0000-000000000000'
 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 PERFORM dispatch.linehaul_validate_receiving_command_versioned(p_operation,p_input,p_routed);
 replay:=dispatch.linehaul_receiving_read_versioned(p_actor,p_session,p_auth,p_environment,p_site,'REPLAY',jsonb_build_object('key',p_key,'operation',p_operation,'command',p_input),p_routed);
 IF replay->'result' IS DISTINCT FROM 'null'::JSONB THEN RETURN replay->'result';END IF;
 t:=dispatch.linehaul_receiving_trip_versioned(p_site,(p_input->>'tripId')::UUID,p_environment,p_routed);
 SELECT * INTO m FROM dispatch.station_manifest WHERE id=t.manifest_id FOR UPDATE;
 SELECT * INTO t FROM dispatch.linehaul_trip WHERE id=t.id FOR UPDATE;
 SELECT * INTO a FROM dispatch.linehaul_trip_assignment WHERE id=t.assignment_id;
 SELECT e.* INTO arrival FROM dispatch.linehaul_transport_event e WHERE e.trip_id=t.id AND e.kind='ARRIVE';
 SELECT * INTO handover FROM dispatch.custody_movement cm WHERE cm.trip_id=t.id AND cm.movement_kind='OUTBOUND_HANDOVER';
 SELECT s.code INTO v_site_code FROM dispatch.carrier_site s WHERE s.id=p_site;
 IF t.version<>(p_input->>'expectedVersion')::BIGINT THEN RAISE EXCEPTION 'PRECONDITION_STALE' USING ERRCODE='23514';END IF;
 IF p_routed THEN PERFORM dispatch.linehaul_handover_route_matches(t.id,t.version,p_input->'routing');PERFORM dispatch.linehaul_handover_effective_route_current(t.id,p_environment);END IF;
 IF t.state NOT IN('ARRIVED','RECEIVING') OR arrival.id IS NULL OR handover.id IS NULL OR a.id IS NULL OR m.id IS NULL
  OR arrival.handover_id<>handover.id OR arrival.assignment_id<>a.id OR arrival.assignment_version<>a.version
 THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 IF p_actor=a.driver_id THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 remaining:=dispatch.linehaul_receiving_remaining(t.id);
 IF cardinality(remaining)=0 THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 FOR item IN SELECT id FROM unnest(remaining)id ORDER BY id LOOP
  PERFORM 1 FROM dispatch.pilot_custody c WHERE c.parcel_id=item.id FOR UPDATE;
 END LOOP;
 IF NOT remaining<@dispatch.linehaul_transport_held(t.id) THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 stamp:=clock_timestamp();version:=t.version;
 IF stamp<arrival.occurred_at THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 IF p_operation='SCAN' THEN
  v_scan_kind:=p_input->'scan'->>'kind';v_scan_value:=p_input->'scan'->>'value';
  IF(SELECT count(*) FROM dispatch.linehaul_receiving_scan s WHERE s.trip_id=t.id)>=1000
   OR EXISTS(SELECT 1 FROM dispatch.linehaul_receiving_scan s WHERE s.arrival_id=arrival.id AND s.actor_id=p_actor AND s.session_id=p_session AND s.kind=v_scan_kind AND s.scan_value=v_scan_value)
  THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
  IF v_scan_kind='SEAL' THEN v_scan_classification:=CASE WHEN v_scan_value=t.seal_id::TEXT THEN 'MATCHED' ELSE 'SEAL_MISMATCH' END;
  ELSE
   -- Decode only the owning renderer's public format, then look solely in this
   -- already-authorized immutable expected set. Never resolve a foreign Order.
   IF v_scan_value ~ '^AP-P-[0-9a-f]{32}$' THEN
    parcel:=substring(v_scan_value FROM 6)::UUID;
    SELECT i.shipment_id INTO shipment FROM dispatch.station_manifest_item i WHERE i.revision_id=m.revision_id AND i.parcel_id=parcel;
   END IF;
   IF shipment IS NULL THEN parcel:=NULL;v_scan_classification:='EXTRA';
   ELSIF EXISTS(SELECT 1 FROM dispatch.linehaul_receiving_item i WHERE i.trip_id=t.id AND i.parcel_id=parcel) THEN v_scan_classification:='ALREADY_RECEIVED';
   ELSE v_scan_classification:='MATCHED';END IF;
  END IF;
  IF v_scan_classification='EXTRA' AND NOT EXISTS(SELECT 1 FROM dispatch.linehaul_receiving_discrepancy d WHERE d.trip_id=t.id AND d.kind='EXTRA' AND d.extra_locator=v_scan_value)
   AND(SELECT count(*) FROM dispatch.linehaul_receiving_discrepancy d WHERE d.trip_id=t.id AND d.kind='EXTRA')>=200
  THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
  scan_id:=gen_random_uuid();
  INSERT INTO dispatch.linehaul_receiving_scan VALUES(scan_id,t.id,t.version,arrival.id,a.id,a.version,p_site,t.seal_id,
   p_actor,p_session,p_auth,p_request,p_environment,p_key,stamp,v_scan_kind,v_scan_value,v_scan_classification,parcel,shipment,CASE WHEN p_routed THEN t.current_reroute_revision_id END);
  PERFORM dispatch.linehaul_receiving_record_cases_versioned(t.id,p_actor,p_session,p_auth,p_environment,p_request,p_key,stamp,'{}'::UUID[],FALSE,p_routed);
 ELSE
  scans:=ARRAY(SELECT id::UUID FROM jsonb_array_elements_text(p_input->'scanIds')id ORDER BY id::UUID);
  IF EXISTS(SELECT 1 FROM unnest(scans)wanted(id) LEFT JOIN dispatch.linehaul_receiving_scan s ON s.id=wanted.id
   WHERE s.id IS NULL OR ROW(s.trip_id,s.arrival_id,s.assignment_id,s.assignment_version,s.site_id,s.seal_id,s.actor_id,s.session_id,s.security_version,s.environment)
    IS DISTINCT FROM ROW(t.id,arrival.id,a.id,a.version,p_site,t.seal_id,p_actor,p_session,p_auth,p_environment)
    OR s.trip_version>t.version OR s.observed_at>stamp)
  THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
  IF p_operation='RECONCILE' THEN
   damaged:=ARRAY(SELECT id::UUID FROM jsonb_array_elements_text(p_input->'damagedParcelIds')id ORDER BY id::UUID);
   IF NOT damaged<@remaining OR EXISTS(SELECT 1 FROM unnest(damaged)expected(id)
    WHERE NOT EXISTS(SELECT 1 FROM dispatch.linehaul_receiving_scan s WHERE s.id=ANY(scans) AND s.kind='PARCEL' AND s.classification='MATCHED' AND s.parcel_id=expected.id))
   THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
   PERFORM dispatch.linehaul_receiving_record_cases_versioned(t.id,p_actor,p_session,p_auth,p_environment,p_request,p_key,stamp,damaged,TRUE,p_routed);
  ELSE
   IF NOT EXISTS(SELECT 1 FROM dispatch.linehaul_receiving_scan s WHERE s.id=ANY(scans) AND s.kind='SEAL' AND s.classification='MATCHED' AND s.scan_value=t.seal_id::TEXT)
   THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
   SELECT coalesce(array_agg(DISTINCT s.parcel_id ORDER BY s.parcel_id),'{}'::UUID[]) INTO accepted
    FROM dispatch.linehaul_receiving_scan s WHERE s.id=ANY(scans) AND s.kind='PARCEL' AND s.classification='MATCHED' AND s.parcel_id=ANY(remaining)
     AND NOT EXISTS(SELECT 1 FROM dispatch.linehaul_receiving_discrepancy d WHERE d.trip_id=t.id AND d.kind='DAMAGED' AND d.state='OPEN' AND d.parcel_id=s.parcel_id);
   IF cardinality(accepted)=0 THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
   PERFORM dispatch.linehaul_receiving_record_cases_versioned(t.id,p_actor,p_session,p_auth,p_environment,p_request,p_key,stamp,'{}'::UUID[],TRUE,p_routed);
   reconciliation:=dispatch.linehaul_receiving_reconciliation(t.id,p_actor,p_session,p_auth);
   receiving_id:=gen_random_uuid();movement:=gen_random_uuid();revision:=gen_random_uuid();version:=t.version+1;
   INSERT INTO dispatch.linehaul_trip_revision VALUES(revision,t.id,version,a.id,p_actor,p_site,p_key,stamp,CASE WHEN p_routed THEN t.current_reroute_revision_id END);
   INSERT INTO dispatch.linehaul_receiving_receipt VALUES(receiving_id,t.id,version,arrival.id,a.id,a.version,p_site,t.seal_id,
    p_actor,p_session,p_auth,p_request,p_environment,p_key,stamp,movement,remaining,accepted,scans,reconciliation,CASE WHEN p_routed THEN t.current_reroute_revision_id END);
   -- Original outbound confirmation columns stay as historical causal anchors.
   -- This receipt is the independent destination actor/arrival/scan proof.
   INSERT INTO dispatch.custody_movement(id,trip_id,trip_version,assignment_id,origin_site_id,driver_id,ops_confirmation_id,driver_confirmation_id,environment,occurred_at,movement_kind,receiving_receipt_id)
    VALUES(movement,t.id,version,a.id,t.origin_site_id,a.driver_id,handover.ops_confirmation_id,handover.driver_confirmation_id,p_environment,stamp,'DESTINATION_RECEIVING',receiving_id);
   INSERT INTO dispatch.custody_movement_item SELECT movement,c.parcel_id,c.shipment_id,c.custody_version,c.custody_version+1
    FROM dispatch.pilot_custody c WHERE c.parcel_id=ANY(accepted) ORDER BY c.parcel_id;
   INSERT INTO dispatch.linehaul_receiving_item SELECT receiving_id,t.id,movement,i.parcel_id,i.shipment_id,
    (SELECT s.id FROM dispatch.linehaul_receiving_scan s WHERE s.id=ANY(scans) AND s.kind='PARCEL' AND s.classification='MATCHED' AND s.parcel_id=i.parcel_id ORDER BY s.id LIMIT 1),
    i.previous_version,i.current_version FROM dispatch.custody_movement_item i WHERE i.movement_id=movement ORDER BY i.parcel_id;
   UPDATE dispatch.pilot_custody c SET current_holder_kind='SITE',current_site_code=v_site_code,current_courier_id=NULL,
    custody_version=c.custody_version+1,current_movement_id=movement WHERE c.parcel_id=ANY(accepted);
   -- Retire only the received current allocation projection, never sealed items,
   -- revisions, decisions, historical manifest allocation or any receipt.
   DELETE FROM dispatch.station_parcel_allocation allocation WHERE allocation.parcel_id=ANY(accepted)
    AND allocation.manifest_id=t.manifest_id AND allocation.site_id=t.origin_site_id AND allocation.state='SEALED';
   UPDATE dispatch.linehaul_trip trip SET version=t.version+1,revision_id=revision,
    state=CASE WHEN cardinality(accepted)=cardinality(remaining) THEN 'RECEIVED' ELSE 'RECEIVING' END,updated_by=p_actor,updated_at=stamp WHERE trip.id=t.id;
   FOR item IN SELECT i.shipment_id,array_agg(i.parcel_id ORDER BY i.parcel_id) parcels FROM dispatch.custody_movement_item i
    WHERE i.movement_id=movement GROUP BY i.shipment_id ORDER BY i.shipment_id LOOP
    SELECT coalesce(max(e.position),0)+1 INTO position FROM dispatch.linehaul_shipment_occurrence e;
    INSERT INTO dispatch.linehaul_shipment_occurrence VALUES(gen_random_uuid(),position,item.shipment_id,movement,t.id,'RECEIVING_CONFIRMED',stamp,
     v_site_code,p_environment,item.parcels,NULL,receiving_id);
   END LOOP;
  END IF;
 END IF;
 hash:=sha256(convert_to(jsonb_build_array(CASE WHEN p_routed THEN 'LINEHAUL_RECEIVING_ROUTING_2'ELSE 'LINEHAUL_RECEIVING_V1'END,p_actor,p_environment,p_site,p_operation,p_input)::TEXT,'UTF8'));
 result:=jsonb_build_object('workspace',dispatch.linehaul_receiving_workspace_versioned(t.id,version,p_actor,p_session,p_auth,p_environment,p_routed),
  'receipt',jsonb_build_object('operationId',p_key,'targetId',t.id,'operation','RECEIVING_'||p_operation,'committedVersion',version,'outcome','COMMITTED','replayed',FALSE));
 INSERT INTO dispatch.station_command_receipt VALUES(p_actor,p_site,p_key,p_session,p_auth,p_request,p_environment,'RECEIVING_'||p_operation,
  'RECEIVING_CONFIRM',hash,t.id,version,result,jsonb_build_object('command',p_input,'arrivalId',arrival.id,'scanId',scan_id,
   'receivingReceiptId',receiving_id,'movementId',movement,'expectedRemaining',to_jsonb(remaining)),audit,stamp);
 INSERT INTO dispatch.station_command_audit VALUES(audit,p_actor,p_site,p_key,p_session,p_auth,p_request,'RECEIVING_'||p_operation,t.id,version,hash,stamp);
 RETURN result;
END $$;

CREATE FUNCTION dispatch.linehaul_complete_receiving_versioned(p_receipt dispatch.station_command_receipt,p_routed BOOLEAN)
RETURNS VOID LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;a dispatch.linehaul_trip_assignment;m dispatch.station_manifest;arrival dispatch.linehaul_transport_event;
 scan dispatch.linehaul_receiving_scan;received dispatch.linehaul_receiving_receipt;movement dispatch.custody_movement;outbound dispatch.custody_movement;
 command JSONB;operation TEXT;before_remaining UUID[];selected UUID[];accepted UUID[];expected UUID[];before_reconciliation JSONB;parcel UUID;shipment UUID;classification TEXT;v_site_code TEXT;BEGIN
 IF p_receipt.operation NOT IN('RECEIVING_SCAN','RECEIVING_RECONCILE','RECEIVING_CONFIRM') OR p_receipt.permission<>'RECEIVING_CONFIRM'
 THEN RAISE EXCEPTION 'STATE_CONFLICT' USING ERRCODE='23514';END IF;
 operation:=substring(p_receipt.operation FROM 11);command:=p_receipt.facts->'command';
 PERFORM dispatch.linehaul_receiving_admit(p_receipt.actor_id,p_receipt.session_id,p_receipt.security_version,p_receipt.environment,p_receipt.site_id,TRUE);
 PERFORM dispatch.linehaul_validate_receiving_command_versioned(operation,command,p_routed);
 t:=dispatch.linehaul_receiving_trip_versioned(p_receipt.site_id,p_receipt.target_id,p_receipt.environment,p_routed);
 IF p_routed THEN PERFORM dispatch.linehaul_handover_route_matches(t.id,(command->>'expectedVersion')::BIGINT,command->'routing');PERFORM dispatch.linehaul_handover_effective_route_current(t.id,p_receipt.environment);END IF;
 SELECT * INTO a FROM dispatch.linehaul_trip_assignment WHERE id=t.assignment_id;
 SELECT * INTO m FROM dispatch.station_manifest WHERE id=t.manifest_id;
 SELECT e.* INTO arrival FROM dispatch.linehaul_transport_event e WHERE e.trip_id=t.id AND e.kind='ARRIVE';
 SELECT * INTO outbound FROM dispatch.custody_movement cm WHERE cm.trip_id=t.id AND cm.movement_kind='OUTBOUND_HANDOVER';
 SELECT s.code INTO v_site_code FROM dispatch.carrier_site s WHERE s.id=p_receipt.site_id;
 IF a.id IS NULL OR m.id IS NULL OR arrival.id IS NULL OR outbound.id IS NULL OR a.driver_id=p_receipt.actor_id
  OR(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_receipt.facts)k) IS DISTINCT FROM ARRAY['arrivalId','command','expectedRemaining','movementId','receivingReceiptId','scanId']::TEXT[]
  OR arrival.id IS DISTINCT FROM(p_receipt.facts->>'arrivalId')::UUID OR arrival.handover_id<>outbound.id OR arrival.assignment_id<>a.id OR arrival.assignment_version<>a.version
  OR(command->>'tripId')::UUID IS DISTINCT FROM t.id OR t.version<>p_receipt.result_version
  OR t.version<>(command->>'expectedVersion')::BIGINT+(CASE WHEN operation='CONFIRM' THEN 1 ELSE 0 END)
  OR p_receipt.input_digest<>sha256(convert_to(jsonb_build_array(CASE WHEN p_routed THEN 'LINEHAUL_RECEIVING_ROUTING_2'ELSE 'LINEHAUL_RECEIVING_V1'END,p_receipt.actor_id,p_receipt.environment,p_receipt.site_id,operation,command)::TEXT,'UTF8'))
 THEN RAISE EXCEPTION 'RECEIVING_COMMAND_RECEIPT_REQUIRED' USING ERRCODE='23514';END IF;
 SELECT array_agg(i.parcel_id ORDER BY i.parcel_id) INTO expected FROM dispatch.station_manifest_item i WHERE i.revision_id=m.revision_id;
 before_remaining:=ARRAY(SELECT i.parcel_id FROM dispatch.station_manifest_item i WHERE i.revision_id=m.revision_id
  AND NOT EXISTS(SELECT 1 FROM dispatch.linehaul_receiving_item accepted_item JOIN dispatch.linehaul_receiving_receipt old_receipt ON old_receipt.id=accepted_item.receipt_id
   WHERE accepted_item.trip_id=t.id AND accepted_item.parcel_id=i.parcel_id AND old_receipt.trip_version<=(command->>'expectedVersion')::BIGINT) ORDER BY i.parcel_id);
 IF cardinality(before_remaining) NOT BETWEEN 1 AND 200 OR p_receipt.facts->'expectedRemaining' IS DISTINCT FROM to_jsonb(before_remaining)
 THEN RAISE EXCEPTION 'RECEIVING_EXACT_SOURCE_REQUIRED' USING ERRCODE='23514';END IF;
 before_reconciliation:=dispatch.linehaul_receiving_reconciliation(t.id,p_receipt.actor_id,p_receipt.session_id,p_receipt.security_version,before_remaining);
 IF operation='SCAN' THEN
  SELECT * INTO scan FROM dispatch.linehaul_receiving_scan WHERE id=(p_receipt.facts->>'scanId')::UUID;
  IF scan.id IS NULL OR ROW(scan.trip_id,scan.trip_version,scan.arrival_id,scan.assignment_id,scan.assignment_version,scan.site_id,scan.seal_id,
   scan.actor_id,scan.session_id,scan.security_version,scan.request_id,scan.environment,scan.operation_key,scan.observed_at,scan.kind,scan.scan_value)
   IS DISTINCT FROM ROW(t.id,t.version,arrival.id,a.id,a.version,p_receipt.site_id,t.seal_id,
   p_receipt.actor_id,p_receipt.session_id,p_receipt.security_version,p_receipt.request_id,p_receipt.environment,p_receipt.operation_key,p_receipt.created_at,command->'scan'->>'kind',command->'scan'->>'value')
   OR p_receipt.facts->'receivingReceiptId' IS DISTINCT FROM 'null'::JSONB OR p_receipt.facts->'movementId' IS DISTINCT FROM 'null'::JSONB
   OR NOT EXISTS(SELECT 1 FROM dispatch.linehaul_receiving_scan x WHERE x.id=scan.id AND x.xmin::TEXT=pg_current_xact_id()::TEXT)
  THEN RAISE EXCEPTION 'RECEIVING_SCAN_REQUIRED' USING ERRCODE='23514';END IF;
  IF scan.kind='SEAL' THEN classification:=CASE WHEN scan.scan_value=t.seal_id::TEXT THEN 'MATCHED' ELSE 'SEAL_MISMATCH' END;
  ELSE
   IF scan.scan_value ~ '^AP-P-[0-9a-f]{32}$' THEN
    parcel:=substring(scan.scan_value FROM 6)::UUID;SELECT i.shipment_id INTO shipment FROM dispatch.station_manifest_item i WHERE i.revision_id=m.revision_id AND i.parcel_id=parcel;
   END IF;
   IF shipment IS NULL THEN parcel:=NULL;classification:='EXTRA';
   ELSIF parcel=ANY(before_remaining) THEN classification:='MATCHED';ELSE classification:='ALREADY_RECEIVED';END IF;
  END IF;
  IF ROW(scan.classification,scan.parcel_id,scan.shipment_id) IS DISTINCT FROM ROW(classification,parcel,shipment)
  THEN RAISE EXCEPTION 'RECEIVING_SCAN_REQUIRED' USING ERRCODE='23514';END IF;
 ELSE
  selected:=ARRAY(SELECT id::UUID FROM jsonb_array_elements_text(command->'scanIds')id ORDER BY id::UUID);
  IF p_receipt.facts->'scanId' IS DISTINCT FROM 'null'::JSONB OR EXISTS(SELECT 1 FROM unnest(selected)wanted(id)
   LEFT JOIN dispatch.linehaul_receiving_scan s ON s.id=wanted.id WHERE s.id IS NULL
   OR ROW(s.trip_id,s.arrival_id,s.assignment_id,s.assignment_version,s.site_id,s.seal_id,s.actor_id,s.session_id,s.security_version,s.environment)
    IS DISTINCT FROM ROW(t.id,arrival.id,a.id,a.version,p_receipt.site_id,t.seal_id,p_receipt.actor_id,p_receipt.session_id,p_receipt.security_version,p_receipt.environment)
   OR s.trip_version>(command->>'expectedVersion')::BIGINT OR s.observed_at>p_receipt.created_at)
  THEN RAISE EXCEPTION 'RECEIVING_SCAN_REQUIRED' USING ERRCODE='23514';END IF;
  IF operation='RECONCILE' THEN
   IF p_receipt.facts->'receivingReceiptId' IS DISTINCT FROM 'null'::JSONB OR p_receipt.facts->'movementId' IS DISTINCT FROM 'null'::JSONB
    OR EXISTS(SELECT 1 FROM jsonb_array_elements_text(command->'damagedParcelIds')damaged
     WHERE NOT(damaged::UUID=ANY(before_remaining)) OR NOT EXISTS(SELECT 1 FROM dispatch.linehaul_receiving_scan s WHERE s.id=ANY(selected)
      AND s.kind='PARCEL' AND s.classification='MATCHED' AND s.parcel_id=damaged::UUID))
   THEN RAISE EXCEPTION 'RECEIVING_RECONCILIATION_REQUIRED' USING ERRCODE='23514';END IF;
  ELSE
   SELECT * INTO received FROM dispatch.linehaul_receiving_receipt WHERE id=(p_receipt.facts->>'receivingReceiptId')::UUID;
   SELECT * INTO movement FROM dispatch.custody_movement WHERE id=received.movement_id;
   SELECT coalesce(array_agg(DISTINCT s.parcel_id ORDER BY s.parcel_id),'{}'::UUID[]) INTO accepted FROM dispatch.linehaul_receiving_scan s
    WHERE s.id=ANY(selected) AND s.kind='PARCEL' AND s.classification='MATCHED' AND s.parcel_id=ANY(before_remaining)
     AND NOT EXISTS(SELECT 1 FROM dispatch.linehaul_receiving_discrepancy d WHERE d.trip_id=t.id AND d.kind='DAMAGED' AND d.state='OPEN' AND d.parcel_id=s.parcel_id);
   IF received.id IS NULL OR movement.id IS NULL OR cardinality(accepted)=0
    OR ROW(received.trip_id,received.trip_version,received.arrival_id,received.assignment_id,received.assignment_version,received.site_id,received.seal_id,
     received.actor_id,received.session_id,received.security_version,received.request_id,received.environment,received.operation_key,received.confirmed_at)
     IS DISTINCT FROM ROW(t.id,t.version,arrival.id,a.id,a.version,p_receipt.site_id,t.seal_id,
     p_receipt.actor_id,p_receipt.session_id,p_receipt.security_version,p_receipt.request_id,p_receipt.environment,p_receipt.operation_key,p_receipt.created_at)
    OR received.expected_remaining IS DISTINCT FROM before_remaining OR received.accepted_parcel_ids IS DISTINCT FROM accepted OR received.scan_ids IS DISTINCT FROM selected
    OR received.reconciliation IS DISTINCT FROM before_reconciliation OR movement.id IS DISTINCT FROM(p_receipt.facts->>'movementId')::UUID
    OR ROW(movement.trip_id,movement.trip_version,movement.assignment_id,movement.origin_site_id,movement.driver_id,movement.ops_confirmation_id,movement.driver_confirmation_id,
     movement.environment,movement.occurred_at,movement.movement_kind,movement.receiving_receipt_id)
     IS DISTINCT FROM ROW(t.id,t.version,a.id,t.origin_site_id,a.driver_id,outbound.ops_confirmation_id,outbound.driver_confirmation_id,
     p_receipt.environment,p_receipt.created_at,'DESTINATION_RECEIVING'::TEXT,received.id)
    OR NOT EXISTS(SELECT 1 FROM dispatch.linehaul_receiving_scan s WHERE s.id=ANY(selected) AND s.kind='SEAL' AND s.classification='MATCHED' AND s.scan_value=t.seal_id::TEXT)
    OR NOT EXISTS(SELECT 1 FROM dispatch.linehaul_receiving_receipt x WHERE x.id=received.id AND x.xmin::TEXT=pg_current_xact_id()::TEXT)
    OR NOT EXISTS(SELECT 1 FROM dispatch.custody_movement x WHERE x.id=movement.id AND x.xmin::TEXT=pg_current_xact_id()::TEXT)
    OR t.state IS DISTINCT FROM(CASE WHEN cardinality(accepted)=cardinality(before_remaining) THEN 'RECEIVED' ELSE 'RECEIVING' END)
   THEN RAISE EXCEPTION 'RECEIVING_CONFIRMATION_REQUIRED' USING ERRCODE='23514';END IF;
   IF(SELECT count(*) FROM dispatch.linehaul_receiving_item i WHERE i.receipt_id=received.id)<>cardinality(accepted)
    OR(SELECT count(*) FROM dispatch.custody_movement_item i WHERE i.movement_id=movement.id)<>cardinality(accepted)
    OR EXISTS(SELECT 1 FROM unnest(accepted)expected_item(id)
     LEFT JOIN dispatch.linehaul_receiving_item i ON i.receipt_id=received.id AND i.parcel_id=expected_item.id
     LEFT JOIN dispatch.station_manifest_item source ON source.revision_id=m.revision_id AND source.parcel_id=i.parcel_id
     LEFT JOIN dispatch.custody_movement_item previous ON previous.movement_id=outbound.id AND previous.parcel_id=i.parcel_id
     LEFT JOIN dispatch.custody_movement_item current_item ON current_item.movement_id=movement.id AND current_item.parcel_id=i.parcel_id
     LEFT JOIN dispatch.pilot_custody c ON c.parcel_id=i.parcel_id
     LEFT JOIN dispatch.linehaul_receiving_scan s ON s.id=i.scan_id
     WHERE i.parcel_id IS NULL OR source.parcel_id IS NULL OR previous.parcel_id IS NULL OR current_item.parcel_id IS NULL OR c.parcel_id IS NULL OR s.id IS NULL
      OR i.trip_id<>t.id OR i.movement_id<>movement.id OR i.shipment_id<>source.shipment_id OR i.previous_version<>previous.current_version OR i.current_version<>i.previous_version+1
      OR current_item.shipment_id<>i.shipment_id OR current_item.previous_version<>i.previous_version OR current_item.current_version<>i.current_version
      OR c.current_holder_kind<>'SITE' OR c.current_site_code IS DISTINCT FROM v_site_code OR c.current_courier_id IS NOT NULL OR c.current_movement_id<>movement.id OR c.custody_version<>i.current_version
      OR s.id<>ALL(selected) OR s.kind<>'PARCEL' OR s.classification<>'MATCHED' OR s.parcel_id<>i.parcel_id OR s.shipment_id<>i.shipment_id
      OR i.xmin::TEXT<>pg_current_xact_id()::TEXT OR current_item.xmin::TEXT<>pg_current_xact_id()::TEXT)
    OR EXISTS(SELECT 1 FROM dispatch.station_parcel_allocation old_projection WHERE old_projection.parcel_id=ANY(accepted) AND old_projection.manifest_id=t.manifest_id)
   THEN RAISE EXCEPTION 'RECEIVING_EXACT_CUSTODY_REQUIRED' USING ERRCODE='23514';END IF;
   IF(SELECT count(*) FROM dispatch.linehaul_shipment_occurrence e WHERE e.receiving_receipt_id=received.id)
     <>(SELECT count(DISTINCT i.shipment_id) FROM dispatch.linehaul_receiving_item i WHERE i.receipt_id=received.id)
    OR EXISTS(SELECT 1 FROM dispatch.linehaul_shipment_occurrence e WHERE e.receiving_receipt_id=received.id AND(
     e.trip_id<>t.id OR e.movement_id<>movement.id OR e.transport_event_id IS NOT NULL OR e.event_type<>'RECEIVING_CONFIRMED'
     OR e.environment<>p_receipt.environment OR e.occurred_at<>p_receipt.created_at OR e.site_code<>v_site_code
     OR e.parcel_ids IS DISTINCT FROM ARRAY(SELECT i.parcel_id FROM dispatch.linehaul_receiving_item i WHERE i.receipt_id=received.id AND i.shipment_id=e.shipment_id ORDER BY i.parcel_id)))
   THEN RAISE EXCEPTION 'RECEIVING_EXACT_SOURCE_REQUIRED' USING ERRCODE='23514';END IF;
  END IF;
 END IF;
 PERFORM dispatch.linehaul_receiving_verify_cases(p_receipt,before_remaining,before_reconciliation);
 IF p_receipt.result->'workspace' IS DISTINCT FROM dispatch.linehaul_receiving_workspace_versioned(t.id,t.version,p_receipt.actor_id,p_receipt.session_id,p_receipt.security_version,p_receipt.environment,p_routed)
  OR p_receipt.result->'receipt' IS DISTINCT FROM jsonb_build_object('operationId',p_receipt.operation_key,'targetId',t.id,'operation',p_receipt.operation,
   'committedVersion',t.version,'outcome','COMMITTED','replayed',FALSE)
 THEN RAISE EXCEPTION 'RECEIVING_RESULT_REQUIRED' USING ERRCODE='23514';END IF;
 IF NOT EXISTS(SELECT 1 FROM dispatch.station_command_audit audit WHERE audit.id=p_receipt.audit_id
  AND ROW(audit.actor_id,audit.site_id,audit.operation_key,audit.session_id,audit.security_version,audit.request_id,audit.operation,audit.target_id,audit.result_version,audit.input_digest,audit.occurred_at)
   IS NOT DISTINCT FROM ROW(p_receipt.actor_id,p_receipt.site_id,p_receipt.operation_key,p_receipt.session_id,p_receipt.security_version,p_receipt.request_id,p_receipt.operation,p_receipt.target_id,p_receipt.result_version,p_receipt.input_digest,p_receipt.created_at)
  AND audit.xmin::TEXT=pg_current_xact_id()::TEXT)
 THEN RAISE EXCEPTION 'MANDATORY_AUDIT_REQUIRED' USING ERRCODE='23514';END IF;
END $$;

CREATE FUNCTION dispatch.linehaul_receiving_read_versioned(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_site UUID,p_mode TEXT,p_input JSONB,p_routed BOOLEAN)
RETURNS JSONB LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE t dispatch.linehaul_trip;r dispatch.station_command_receipt;key UUID;command JSONB;after_id UUID;page_size INTEGER;
 items JSONB:='[]'::JSONB;total BIGINT;last_id UUID;next_id UUID;seen BIGINT:=0;BEGIN
 PERFORM dispatch.linehaul_receiving_admit(p_actor,p_session,p_auth,p_environment,p_site,p_mode IN('COMMAND','REPLAY'));
 IF p_mode IS NULL OR p_mode NOT IN('LIST','DETAIL','COMMAND','REPLAY') OR jsonb_typeof(p_input) IS DISTINCT FROM 'object'
 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 IF p_mode='DETAIL' THEN
  IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input)k) IS DISTINCT FROM ARRAY['tripId']::TEXT[]
   OR jsonb_typeof(p_input->'tripId') IS DISTINCT FROM 'string' OR(p_input->>'tripId')::UUID='00000000-0000-0000-0000-000000000000'
  THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  t:=dispatch.linehaul_receiving_trip_versioned(p_site,(p_input->>'tripId')::UUID,p_environment,p_routed);
  RETURN dispatch.linehaul_receiving_workspace_versioned(t.id,t.version,p_actor,p_session,p_auth,p_environment,p_routed);
 ELSIF p_mode IN('COMMAND','REPLAY') THEN
  IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input)k) IS DISTINCT FROM
   (CASE WHEN p_mode='COMMAND' THEN ARRAY['key']::TEXT[] ELSE ARRAY['command','key','operation']::TEXT[] END)
   OR jsonb_typeof(p_input->'key') IS DISTINCT FROM 'string' OR(p_input->>'key')::UUID='00000000-0000-0000-0000-000000000000'
  THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
  key:=(p_input->>'key')::UUID;
  IF p_mode='REPLAY' THEN
   command:=p_input->'command';PERFORM dispatch.linehaul_validate_receiving_command_versioned(p_input->>'operation',command,p_routed);
   PERFORM 1 FROM dispatch.linehaul_trip WHERE id=(command->>'tripId')::UUID AND(CASE WHEN p_routed THEN dispatch.linehaul_handover_effective_destination(id)ELSE destination_site_id END)=p_site;
   IF NOT FOUND THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
  END IF;
  SELECT * INTO r FROM dispatch.station_command_receipt receipt WHERE receipt.actor_id=p_actor AND receipt.site_id=p_site AND receipt.operation_key=key;
  IF r.operation_key IS NULL THEN
   IF p_mode='REPLAY' THEN RETURN jsonb_build_object('result',NULL);END IF;
   RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';
  END IF;
  IF r.operation NOT IN('RECEIVING_SCAN','RECEIVING_RECONCILE','RECEIVING_CONFIRM') THEN
   IF p_mode='REPLAY' THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514';END IF;
   RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';
  END IF;
  PERFORM 1 FROM dispatch.linehaul_trip WHERE id=r.target_id AND(CASE WHEN p_routed THEN dispatch.linehaul_handover_effective_destination(id)ELSE destination_site_id END)=p_site;
  IF NOT FOUND THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
  IF r.environment<>p_environment OR(r.result#>>'{workspace,schemaVersion}'IS DISTINCT FROM CASE WHEN p_routed THEN 'LINEHAUL_RECEIVING_ROUTING_2'ELSE 'LINEHAUL_RECEIVING_1'END) OR(p_mode='REPLAY' AND(r.operation<>'RECEIVING_'||(p_input->>'operation') OR r.facts->'command' IS DISTINCT FROM command))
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
 -- Validate both original and approved receiver scope before the legacy WHERE
 -- predicate could disguise a diverted incoming Trip as a checked empty source.
 IF NOT p_routed THEN PERFORM dispatch.linehaul_reroute_legacy_guard(NULL,p_site,p_input,TRUE);END IF;
 SELECT count(*) INTO total FROM dispatch.linehaul_trip trip WHERE (CASE WHEN p_routed THEN dispatch.linehaul_handover_effective_destination(trip.id)ELSE trip.destination_site_id END)=p_site;
 FOR t IN SELECT trip.* FROM dispatch.linehaul_trip trip WHERE (CASE WHEN p_routed THEN dispatch.linehaul_handover_effective_destination(trip.id)ELSE trip.destination_site_id END)=p_site AND(after_id IS NULL OR trip.id>after_id) ORDER BY trip.id LIMIT page_size+1 LOOP
  seen:=seen+1;IF seen<=page_size THEN items:=items||jsonb_build_array(CASE WHEN p_routed THEN jsonb_build_object('trip',dispatch.linehaul_lifecycle_summary(t.id,t.version),'effectiveRoute',dispatch.linehaul_reroute_effective_json(t.id,t.version))ELSE dispatch.linehaul_lifecycle_summary(t.id,t.version)END);last_id:=t.id;ELSE next_id:=last_id;END IF;
 END LOOP;
 RETURN jsonb_build_object('siteId',p_site,'items',items,'total',total,'nextAfter',next_id)||CASE WHEN p_routed THEN jsonb_build_object('schemaVersion','LINEHAUL_RECEIVING_PAGE_ROUTING_2')ELSE '{}'::JSONB END;
END $$;

CREATE OR REPLACE FUNCTION dispatch.linehaul_receiving_read(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_site UUID,p_mode TEXT,p_input JSONB)
RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE routed BOOLEAN:=p_mode IN('LIST_ROUTING_2','DETAIL_ROUTING_2','COMMAND_ROUTING_2','REPLAY_ROUTING_2');BEGIN
 RETURN dispatch.linehaul_receiving_read_versioned(p_actor,p_session,p_auth,p_environment,p_site,CASE WHEN routed THEN left(p_mode,length(p_mode)-10)ELSE p_mode END,p_input,routed);
END $$;
CREATE OR REPLACE FUNCTION dispatch.linehaul_receiving_command(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_site UUID,p_key UUID,p_request UUID,p_operation TEXT,p_input JSONB)
RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE routed BOOLEAN:=p_operation IN('SCAN_ROUTING_2','RECONCILE_ROUTING_2','CONFIRM_ROUTING_2');BEGIN
 RETURN dispatch.linehaul_receiving_command_versioned(p_actor,p_session,p_auth,p_environment,p_site,p_key,p_request,CASE WHEN routed THEN left(p_operation,length(p_operation)-10)ELSE p_operation END,p_input,routed);
END $$;
CREATE OR REPLACE FUNCTION dispatch.linehaul_complete_receiving(p_receipt dispatch.station_command_receipt)
RETURNS VOID LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE schema_name TEXT:=p_receipt.result#>>'{workspace,schemaVersion}';BEGIN
 IF schema_name IS NULL OR schema_name NOT IN('LINEHAUL_RECEIVING_1','LINEHAUL_RECEIVING_ROUTING_2')THEN RAISE EXCEPTION 'RECEIVING_RESULT_REQUIRED' USING ERRCODE='23514';END IF;
 PERFORM dispatch.linehaul_complete_receiving_versioned(p_receipt,schema_name='LINEHAUL_RECEIVING_ROUTING_2');
END $$;

DO $$ DECLARE f RECORD;BEGIN FOR f IN SELECT p.oid::regprocedure signature FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname='dispatch'AND p.proname IN('linehaul_receiving_trip_versioned','linehaul_receiving_workspace_versioned','linehaul_validate_receiving_command_versioned','linehaul_receiving_record_cases_versioned','linehaul_receiving_command_versioned','linehaul_complete_receiving_versioned','linehaul_receiving_read_versioned')LOOP EXECUTE format('REVOKE ALL ON FUNCTION %s FROM PUBLIC,"${runtimeRole}"',f.signature);END LOOP;END $$;
