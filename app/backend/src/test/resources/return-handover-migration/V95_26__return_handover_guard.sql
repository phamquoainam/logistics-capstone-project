DO $owner$
DECLARE writer name;
BEGIN
    SELECT pg_get_userbyid(nspowner) INTO STRICT writer FROM pg_namespace WHERE nspname='dispatch';
    IF current_database() !~ '^argopost_admin_uat_[a-f0-9]{12}$'
       OR NOT EXISTS (SELECT FROM pg_roles WHERE rolname=writer AND NOT rolcanlogin
           AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
       OR pg_has_role('${runtimeRole}',writer,'MEMBER')
    THEN RAISE EXCEPTION 'RETURN_HANDOVER_OWNER_REQUIRED' USING ERRCODE='42501'; END IF;
    EXECUTE format('SET LOCAL ROLE %I',writer);
END $owner$;

-- Isolated TEST only. V95.25 must already be present. No client-supplied
-- return flags: only a committed trip receipt can select this path.
-- Parse and bind the physical projection at installation, including on an
-- empty database. The caller validates the two canonical Orders items first.
CREATE FUNCTION dispatch.return_handover_pair_matches(t dispatch.linehaul_trip, plan jsonb, driver uuid)
RETURNS boolean LANGUAGE sql SECURITY INVOKER SET search_path=pg_catalog
BEGIN ATOMIC
    -- The original V95.18 proof requires SITE and cannot be reused after
    -- movement. Follow both exact handback rows to their immediate successors.
    SELECT count(DISTINCT i.parcel_id)=2
      FROM jsonb_array_elements(plan->'expected') e
      JOIN dispatch.station_handback_receipt h ON h.id=(e->>'receiptId')::uuid
       AND h.site_id=t.origin_site_id AND h.shipment_id=(plan->>'shipmentId')::uuid
      JOIN dispatch.station_handback_item i ON i.receipt_id=h.id AND i.parcel_id=(e->>'parcelId')::uuid
       AND i.request_id=(e->>'designationId')::uuid
      JOIN dispatch.custody_movement_item previous ON previous.movement_id=h.movement_id
       AND previous.parcel_id=i.parcel_id AND previous.shipment_id=h.shipment_id
       AND previous.current_version=i.current_version AND previous.previous_version=i.previous_version
      JOIN dispatch.pilot_custody c ON c.parcel_id=i.parcel_id AND c.shipment_id=h.shipment_id
      JOIN dispatch.carrier_site s ON s.id=h.site_id
     WHERE (t.state='ASSIGNED' AND c.current_holder_kind='SITE' AND c.current_site_code=s.code
            AND c.current_courier_id IS NULL AND c.current_movement_id=h.movement_id
            AND c.custody_version=i.current_version)
        OR (t.state='HANDOVER_CONFIRMED' AND c.current_holder_kind='COURIER'
            AND c.current_courier_id=driver AND c.current_site_code IS NULL
            AND c.custody_version=i.current_version+1 AND EXISTS (
                SELECT FROM dispatch.custody_movement m JOIN dispatch.custody_movement_item b
                  ON b.movement_id=m.id AND b.parcel_id=c.parcel_id AND b.shipment_id=c.shipment_id
                 WHERE m.id=c.current_movement_id AND m.movement_kind='OUTBOUND_HANDOVER'
                   AND m.trip_id=t.id AND m.trip_version=t.version AND m.assignment_id=t.assignment_id
                   AND m.driver_id=driver AND b.previous_version=i.current_version
                   AND b.current_version=c.custody_version));
END;
REVOKE ALL ON FUNCTION dispatch.return_handover_pair_matches(dispatch.linehaul_trip,jsonb,uuid)
    FROM PUBLIC,"${runtimeRole}";

CREATE FUNCTION dispatch.require_return_handover(t dispatch.linehaul_trip, p_env text)
RETURNS void LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $guard$
DECLARE
    r dispatch.station_command_receipt;
    plan jsonb;
    leg jsonb;
    driver uuid;
    shipment uuid;
BEGIN
    IF t.id IS NULL OR t.manifest_id IS NULL OR NOT EXISTS (
        SELECT FROM dispatch.linehaul_trip x WHERE x.id=t.id AND x.manifest_id=t.manifest_id
    ) THEN
        RAISE EXCEPTION 'RETURN_TRIP_REQUIRED' USING ERRCODE='42501';
    END IF;
    SELECT x.* INTO r FROM dispatch.station_command_receipt x
     WHERE x.target_id=t.id AND x.operation='TRIP_CREATE' AND x.return_plan IS NOT NULL;
    IF NOT FOUND THEN
        IF EXISTS (SELECT FROM dispatch.station_command_receipt m WHERE m.target_id=t.manifest_id
                   AND m.operation='MANIFEST_CREATE' AND m.return_plan IS NOT NULL)
        THEN RAISE EXCEPTION 'RETURN_TRIP_REQUIRED' USING ERRCODE='42501'; END IF;
        RETURN;
    END IF;

    plan:=r.return_plan;
    leg:=r.facts#>'{source,route}';
    driver:=(r.facts#>>'{command,driverId}')::uuid;
    shipment:=(plan->>'shipmentId')::uuid;
    IF p_env IS DISTINCT FROM 'TEST' OR r.environment IS DISTINCT FROM p_env
       OR r.actor_id IS DISTINCT FROM t.created_by OR r.site_id IS DISTINCT FROM t.origin_site_id
       OR r.result_version<>1 OR plan->'revision' IS DISTINCT FROM '2'::jsonb
       OR jsonb_array_length(plan->'expected') IS DISTINCT FROM 2
       OR t.current_reroute_revision_id IS NOT NULL
       OR NOT ((t.state='ASSIGNED' AND t.version=1) OR (t.state='HANDOVER_CONFIRMED' AND t.version=2))
       OR NOT EXISTS (SELECT FROM dispatch.linehaul_trip_assignment a
             WHERE a.id=t.assignment_id AND a.trip_id=t.id AND a.driver_id=driver AND a.version=1
               AND a.operation_key=r.operation_key AND a.actor_id=r.actor_id
               AND a.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid)
       OR (SELECT count(*) FROM dispatch.station_command_receipt x WHERE x.target_id=t.id
            AND x.operation='TRIP_CREATE' AND x.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid)<>1
    THEN RAISE EXCEPTION 'RETURN_TRIP_REQUIRED' USING ERRCODE='42501'; END IF;

    -- The planner is the original approver-independent actor, not the driver
    -- or the clerk confirming this handover. Never replay a planner session.
    IF orders.require_current_return_leg((plan->>'actionId')::uuid,2,shipment,r.actor_id,
            plan->'expected',leg) IS NOT TRUE
       OR dispatch.station_manifest_same_route(leg,dispatch.station_manifest_route(
              r.site_id,p_env,dispatch.station_manifest_reference(leg))) IS NOT TRUE
       OR merchant.require_published_return_leg(leg,r.facts->'coverage') IS NOT TRUE
    THEN RAISE EXCEPTION 'RETURN_LEG_REQUIRED' USING ERRCODE='42501'; END IF;
    PERFORM dispatch.station_require_coverage_window(r.facts->'coverage');

    -- Match V82 lock order. A stale pre-lock trip must never authorize a
    -- command after reassignment. Recovery sees the same committed pair.
    PERFORM 1 FROM dispatch.station_manifest WHERE id=t.manifest_id FOR UPDATE;
    PERFORM 1 FROM dispatch.linehaul_trip current_trip
     WHERE current_trip.id=t.id AND current_trip.version=t.version
       AND current_trip.assignment_id=t.assignment_id AND current_trip.state=t.state FOR UPDATE;
    IF NOT FOUND THEN RAISE EXCEPTION 'RETURN_TRIP_CHANGED' USING ERRCODE='23514'; END IF;
    PERFORM 1 FROM dispatch.pilot_custody held WHERE held.shipment_id=shipment
       AND held.parcel_id IN (SELECT (e->>'parcelId')::uuid FROM jsonb_array_elements(plan->'expected') e)
     ORDER BY held.parcel_id FOR UPDATE;

    IF dispatch.linehaul_handover_manifest(t.id) IS DISTINCT FROM r.facts->'source'
       OR dispatch.linehaul_driver(driver,p_env,t.origin_site_id,t.destination_site_id) IS NULL
    THEN RAISE EXCEPTION 'RETURN_TRIP_CHANGED' USING ERRCODE='23514'; END IF;
    IF t.state='HANDOVER_CONFIRMED' THEN
        -- V82 verifies both confirmations, scan sets, seal, audit and assignment.
        PERFORM dispatch.linehaul_handover_origin_source_versioned(t.id,p_env,false);
    END IF;

    IF dispatch.return_handover_pair_matches(t,plan,driver) IS NOT TRUE
    THEN RAISE EXCEPTION 'RETURN_CUSTODY_REQUIRED' USING ERRCODE='42501'; END IF;

    -- V95.23 is a planning proof. Neither the immutable request nor a clear
    -- delivery restriction proves current dispute and requester authority.
    -- Until Orders supplies that contract, never issue a T14 handover.
    RAISE EXCEPTION 'RETURN_HANDOVER_SOURCE_UNAVAILABLE' USING ERRCODE='42501';
END $guard$;
REVOKE ALL ON FUNCTION dispatch.require_return_handover(dispatch.linehaul_trip,text)
    FROM PUBLIC,"${runtimeRole}";

-- V82 resolves the authorized trip here for command, key recovery, replay
-- and the deferred receipt check. Keep its existing signature and ACL.
DO $bind$
DECLARE f text;
BEGIN
    SELECT pg_get_functiondef(oid) INTO STRICT f FROM pg_proc
     WHERE oid='dispatch.linehaul_handover_trip_versioned(uuid,uuid,bigint,text,text,uuid,uuid,boolean,boolean)'::regprocedure
       AND proowner=current_user::regrole AND NOT prosecdef
       AND NOT has_function_privilege('${runtimeRole}',oid,'EXECUTE');
    IF cardinality(string_to_array(f,'RETURN t;'))<>2 OR position('require_return_handover' IN f)>0
    THEN RAISE EXCEPTION 'RETURN_HANDOVER_BASELINE_REQUIRED' USING ERRCODE='42501'; END IF;
    EXECUTE replace(f,'RETURN t;',
        'IF p_write THEN PERFORM dispatch.require_return_handover(t,p_environment); END IF; RETURN t;');
END $bind$;
RESET ROLE;
