-- Current physical chain follows each immutable Receiving route, not the original Trip endpoint.
-- Existing read body only: same native admission, schema1, signature, OID, owner and ACL.
DO $$ DECLARE owner_name NAME;BEGIN
 SELECT pg_get_userbyid(nspowner)INTO owner_name FROM pg_namespace WHERE nspname='dispatch';
 IF NOT EXISTS(SELECT 1 FROM pg_roles WHERE rolname=owner_name AND NOT rolcanlogin AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
 OR pg_has_role('${runtimeRole}',owner_name,'MEMBER')THEN RAISE EXCEPTION 'LINEHAUL_NOLOGIN_OWNER_REQUIRED' USING ERRCODE='42501';END IF;
END $$;
DO $$ BEGIN EXECUTE format('SET LOCAL ROLE %I',(SELECT pg_get_userbyid(nspowner)FROM pg_namespace WHERE nspname='dispatch'));END $$;

CREATE OR REPLACE FUNCTION dispatch.destination_delivery_read(p_actor UUID,p_session UUID,p_auth BIGINT,p_environment TEXT,p_site UUID,p_mode TEXT,p_input JSONB)
RETURNS JSONB LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE c dispatch.pilot_custody;site dispatch.carrier_site;sv dispatch.carrier_site_version;
 exact_id UUID;after_id UUID;page_size INTEGER;total BIGINT;items JSONB:='[]'::JSONB;next_id UUID;last_id UUID;seen BIGINT:=0;
 grants JSONB;current_grants JSONB;chain RECORD;expected_version BIGINT;pending_trip UUID;pending_driver UUID;
 current_code TEXT;revision BYTEA;receiving JSONB;cases JSONB;
BEGIN
 PERFORM dispatch.linehaul_receiving_admit(p_actor,p_session,p_auth,p_environment,p_site,FALSE);
 SELECT jsonb_agg(jsonb_build_array(g.id,g.version,g.permission) ORDER BY g.permission) INTO grants
 FROM dispatch.operational_site_assignment g WHERE g.account_id=p_actor AND g.site_id=p_site
  AND g.permission IN('SITE_READ','STATION_INVENTORY_READ','RECEIVING_READ','DELIVERY_ELIGIBILITY_READ')
  AND g.state='ACTIVE' AND g.effective_from<=clock_timestamp() AND g.effective_to>clock_timestamp();
 IF jsonb_array_length(grants) IS DISTINCT FROM 4 THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 IF p_mode IS NULL OR p_mode NOT IN('LIST','DETAIL') OR jsonb_typeof(p_input) IS DISTINCT FROM 'object'
 THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END IF;
 BEGIN
  IF p_mode='DETAIL' THEN
   IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input)k) IS DISTINCT FROM ARRAY['parcelId']::TEXT[]
    OR jsonb_typeof(p_input->'parcelId') IS DISTINCT FROM 'string' THEN RAISE EXCEPTION 'INVALID_INPUT';END IF;
   exact_id:=(p_input->>'parcelId')::UUID;page_size:=1;
  ELSE
   IF(SELECT array_agg(k ORDER BY k) FROM jsonb_object_keys(p_input)k) IS DISTINCT FROM ARRAY['after','limit','parcelId']::TEXT[]
    OR jsonb_typeof(p_input->'parcelId') NOT IN('string','null') OR jsonb_typeof(p_input->'after') NOT IN('string','null')
    OR jsonb_typeof(p_input->'limit') IS DISTINCT FROM 'number' OR p_input->>'limit' !~ '^[1-9][0-9]?$'
    THEN RAISE EXCEPTION 'INVALID_INPUT';END IF;
   exact_id:=(p_input->>'parcelId')::UUID;after_id:=(p_input->>'after')::UUID;page_size:=(p_input->>'limit')::INTEGER;
  END IF;
  IF page_size NOT BETWEEN 1 AND 50 OR(exact_id IS NOT NULL AND(exact_id::TEXT IS DISTINCT FROM p_input->>'parcelId'
    OR exact_id='00000000-0000-0000-0000-000000000000'))
   OR(after_id IS NOT NULL AND(after_id::TEXT IS DISTINCT FROM p_input->>'after' OR after_id='00000000-0000-0000-0000-000000000000'))
   OR(p_mode='DETAIL' AND exact_id IS NULL) THEN RAISE EXCEPTION 'INVALID_INPUT';END IF;
 EXCEPTION WHEN OTHERS THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';END;
 SELECT * INTO site FROM dispatch.carrier_site s WHERE s.id=p_site;
 SELECT * INTO sv FROM dispatch.carrier_site_version v WHERE v.site_id=p_site AND v.effective_from<=clock_timestamp() ORDER BY v.version DESC LIMIT 1;
 IF site.id IS NULL OR sv.id IS NULL OR sv.environment<>p_environment OR sv.state<>'ACTIVE'
  OR(sv.effective_to IS NOT NULL AND sv.effective_to<=clock_timestamp())
 THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 SELECT count(*) INTO total FROM dispatch.pilot_custody held WHERE held.current_holder_kind='SITE'
  AND held.current_site_code=site.code AND(exact_id IS NULL OR held.parcel_id=exact_id);
 IF p_mode='DETAIL' AND total<>1 THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514';END IF;
 FOR c IN SELECT held.* FROM dispatch.pilot_custody held WHERE held.current_holder_kind='SITE'
  AND held.current_site_code=site.code AND(exact_id IS NULL OR held.parcel_id=exact_id)
  AND(after_id IS NULL OR held.parcel_id>after_id) ORDER BY held.parcel_id LIMIT page_size+1 LOOP
  seen:=seen+1;IF seen>page_size THEN next_id:=last_id;EXIT;END IF;
  IF c.custody_version%2<>1 THEN RAISE EXCEPTION 'ELIGIBILITY_UNAVAILABLE' USING ERRCODE='23514';END IF;
  expected_version:=2;pending_trip:=NULL;pending_driver:=NULL;current_code:=c.station_code;receiving:=NULL;
  revision:=sha256(convert_to(jsonb_build_array('DESTINATION_PHYSICAL_PATH_1',c.parcel_id,c.shipment_id,c.acceptance_id,c.station_code)::TEXT,'UTF8'));
  FOR chain IN SELECT i.*,m.id AS movement,m.movement_kind,m.trip_id,m.trip_version,m.driver_id,m.environment,
    m.receiving_receipt_id,t.origin_site_id,
    CASE WHEN r.reroute_revision_id IS NULL THEN t.destination_site_id ELSE rr.destination_site_id END AS destination_site_id,
    origin.code AS origin_code,destination.code AS destination_code,
    CASE WHEN r.reroute_revision_id IS NULL THEN manifest.route ELSE rr.effective_leg END AS route,
    r.reroute_revision_id AS receiving_route_revision_id,rr.id AS captured_route_revision_id,rr.environment AS route_environment,
    r.id AS receipt_id,r.site_id AS receipt_site,r.movement_id AS receipt_movement,r.trip_id AS receipt_trip,
    r.trip_version AS receipt_version,r.arrival_id,r.confirmed_at,r.accepted_parcel_ids,
    ri.current_version AS receiving_version,ri.previous_version AS receiving_previous,ri.shipment_id AS receiving_shipment,
    arrival.kind AS arrival_kind,arrival.trip_id AS arrival_trip,arrival.destination_site_id AS arrival_destination,arrival.reroute_revision_id AS arrival_route_revision_id
   FROM dispatch.custody_movement_item i JOIN dispatch.custody_movement m ON m.id=i.movement_id
   JOIN dispatch.linehaul_trip t ON t.id=m.trip_id JOIN dispatch.station_manifest manifest ON manifest.id=t.manifest_id
   JOIN dispatch.carrier_site origin ON origin.id=t.origin_site_id
   LEFT JOIN dispatch.linehaul_receiving_receipt r ON r.id=m.receiving_receipt_id
   LEFT JOIN dispatch.linehaul_reroute_revision rr ON rr.id=r.reroute_revision_id AND rr.trip_id=t.id
   JOIN dispatch.carrier_site destination ON destination.id=CASE WHEN r.reroute_revision_id IS NULL THEN t.destination_site_id ELSE rr.destination_site_id END
   LEFT JOIN dispatch.linehaul_receiving_item ri ON ri.receipt_id=r.id AND ri.parcel_id=i.parcel_id AND ri.movement_id=m.id
   LEFT JOIN dispatch.linehaul_transport_event arrival ON arrival.id=r.arrival_id
   WHERE i.parcel_id=c.parcel_id AND i.current_version<=c.custody_version ORDER BY i.current_version LOOP
   IF chain.shipment_id<>c.shipment_id OR chain.environment<>p_environment OR chain.current_version<>expected_version
    OR chain.previous_version<>expected_version-1 THEN RAISE EXCEPTION 'ELIGIBILITY_UNAVAILABLE' USING ERRCODE='23514';END IF;
   IF expected_version%2=0 THEN
    IF chain.movement_kind<>'OUTBOUND_HANDOVER' OR chain.origin_code<>current_code OR pending_trip IS NOT NULL
     THEN RAISE EXCEPTION 'ELIGIBILITY_UNAVAILABLE' USING ERRCODE='23514';END IF;
    pending_trip:=chain.trip_id;pending_driver:=chain.driver_id;receiving:=NULL;
   ELSE
    IF chain.movement_kind<>'DESTINATION_RECEIVING' OR chain.trip_id IS DISTINCT FROM pending_trip
     OR chain.driver_id IS DISTINCT FROM pending_driver OR chain.receipt_id IS NULL
     OR chain.receipt_trip IS DISTINCT FROM chain.trip_id OR chain.receipt_movement IS DISTINCT FROM chain.movement
     OR chain.receipt_site IS DISTINCT FROM chain.destination_site_id OR chain.receipt_version IS DISTINCT FROM chain.trip_version
     OR chain.receiving_shipment IS DISTINCT FROM c.shipment_id OR chain.receiving_version IS DISTINCT FROM expected_version
     OR chain.receiving_previous IS DISTINCT FROM expected_version-1 OR NOT coalesce(c.parcel_id=ANY(chain.accepted_parcel_ids),FALSE)
     OR chain.arrival_kind IS DISTINCT FROM 'ARRIVE' OR chain.arrival_trip IS DISTINCT FROM chain.trip_id
     OR chain.arrival_destination IS DISTINCT FROM chain.destination_site_id
     OR chain.receiving_route_revision_id IS DISTINCT FROM dispatch.linehaul_reroute_at_version(chain.trip_id,chain.receipt_version)
     OR chain.arrival_route_revision_id IS DISTINCT FROM chain.receiving_route_revision_id
     OR(chain.receiving_route_revision_id IS NOT NULL AND(chain.captured_route_revision_id IS DISTINCT FROM chain.receiving_route_revision_id
      OR chain.route_environment IS DISTINCT FROM p_environment))
     THEN RAISE EXCEPTION 'ELIGIBILITY_UNAVAILABLE' USING ERRCODE='23514';END IF;
    current_code:=chain.destination_code;pending_trip:=NULL;pending_driver:=NULL;
    receiving:=jsonb_build_object('receiptId',chain.receipt_id,'movementId',chain.movement,'tripId',chain.trip_id,
     'tripVersion',chain.trip_version,'arrivalId',chain.arrival_id,'confirmedAt',chain.confirmed_at,'route',chain.route);
   END IF;
   revision:=sha256(revision||sha256(convert_to(jsonb_build_array(chain.movement,chain.current_version,chain.trip_id,
    chain.trip_version,chain.receiving_receipt_id)::TEXT,'UTF8')));
   -- Keep every original non-rerouted physical hash byte-compatible. The new
   -- branch binds the immutable route captured by this actual Receiving receipt.
   IF chain.receiving_route_revision_id IS NOT NULL THEN
    revision:=sha256(revision||sha256(convert_to(jsonb_build_array('ROUTED_RECEIVING_PATH_1',chain.receiving_route_revision_id,chain.route)::TEXT,'UTF8')));
   END IF;
   expected_version:=expected_version+1;
  END LOOP;
  IF expected_version<>c.custody_version+1 OR current_code<>site.code OR pending_trip IS NOT NULL
   OR(c.custody_version=1 AND(c.current_movement_id IS NOT NULL OR receiving IS NOT NULL))
   OR(c.custody_version>1 AND(receiving IS NULL OR(receiving->>'movementId')::UUID IS DISTINCT FROM c.current_movement_id))
   THEN RAISE EXCEPTION 'ELIGIBILITY_UNAVAILABLE' USING ERRCODE='23514';END IF;
  SELECT coalesce(jsonb_agg(jsonb_build_object('id',d.id,'kind',d.kind,'recordedAt',d.recorded_at) ORDER BY d.id),'[]'::JSONB) INTO cases
  FROM dispatch.linehaul_receiving_discrepancy d WHERE d.environment=p_environment AND d.state='OPEN'
   AND d.held_parcel_ids @> ARRAY[c.parcel_id]::UUID[];
  items:=items||jsonb_build_array(jsonb_build_object('parcelId',c.parcel_id,'shipmentId',c.shipment_id,'custodyVersion',c.custody_version,
   'currentMovementId',c.current_movement_id,'receiving',receiving,'completedLegs',(c.custody_version-1)/2,
   'physicalRevision',encode(revision,'hex'),'discrepancies',cases));
  last_id:=c.parcel_id;
 END LOOP;
 PERFORM dispatch.linehaul_receiving_admit(p_actor,p_session,p_auth,p_environment,p_site,FALSE);
 SELECT jsonb_agg(jsonb_build_array(g.id,g.version,g.permission) ORDER BY g.permission) INTO current_grants
 FROM dispatch.operational_site_assignment g WHERE g.account_id=p_actor AND g.site_id=p_site
  AND g.permission IN('SITE_READ','STATION_INVENTORY_READ','RECEIVING_READ','DELIVERY_ELIGIBILITY_READ')
  AND g.state='ACTIVE' AND g.effective_from<=clock_timestamp() AND g.effective_to>clock_timestamp();
 IF current_grants IS DISTINCT FROM grants OR sv.version IS DISTINCT FROM(SELECT max(v.version) FROM dispatch.carrier_site_version v
  WHERE v.site_id=p_site AND v.effective_from<=clock_timestamp()) THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501';END IF;
 RETURN jsonb_build_object('schemaVersion','DESTINATION_DELIVERY_FACTS_1','site',jsonb_build_object('id',site.id,'code',site.code,
  'type',site.type,'areaCode',sv.area_code,'version',sv.version),'items',items,'total',total,'nextAfter',next_id);
END $$;
