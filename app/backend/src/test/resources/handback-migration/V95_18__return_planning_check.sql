-- TEST only. The existing Handback entry point keeps its owner and Runtime ACL.
DO $owner$
DECLARE writer name;
BEGIN
    SELECT pg_get_userbyid(nspowner) INTO STRICT writer FROM pg_namespace WHERE nspname='dispatch';
    IF current_database() !~ '^argopost_admin_uat_[a-f0-9]{12}$'
       OR NOT EXISTS (SELECT FROM pg_roles WHERE rolname=writer AND NOT rolcanlogin
           AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
       OR pg_has_role('${runtimeRole}',writer,'MEMBER')
       OR NOT EXISTS (SELECT FROM pg_proc f JOIN pg_roles r ON r.oid=f.proowner
            WHERE r.rolname=writer AND NOT f.prosecdef AND f.prorettype='boolean'::regtype
            AND f.oid=to_regprocedure('orders.require_current_return_routing(uuid,uuid,bigint,uuid,jsonb)'))
       OR has_function_privilege('${runtimeRole}','orders.require_current_return_routing(uuid,uuid,bigint,uuid,jsonb)','EXECUTE')
       OR NOT has_function_privilege('${runtimeRole}','dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)','EXECUTE')
       OR NOT EXISTS (SELECT FROM pg_proc f JOIN pg_roles r ON r.oid=f.proowner
            WHERE r.rolname=writer AND f.prosecdef
            AND f.oid=to_regprocedure('dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)'))
    THEN RAISE EXCEPTION 'T14_PLANNING_BASELINE_REQUIRED' USING ERRCODE='42501'; END IF;
    EXECUTE format('SET LOCAL ROLE %I',writer);
END $owner$;

-- Only the fixture owner assigns duties. No grants or assignments are seeded.
CREATE TABLE dispatch.return_planning_assignment (
    actor_id uuid NOT NULL REFERENCES identity.user_account(id),
    station_id uuid NOT NULL REFERENCES dispatch.carrier_site(id),
    action_id uuid NOT NULL CHECK(action_id <> '00000000-0000-0000-0000-000000000000'),
    action_revision bigint NOT NULL CHECK(action_revision=2),
    valid_from timestamptz NOT NULL CHECK(isfinite(valid_from)),
    valid_until timestamptz NOT NULL CHECK(isfinite(valid_until) AND valid_from < valid_until),
    revoked_at timestamptz CHECK(isfinite(revoked_at)),
    PRIMARY KEY (actor_id,station_id,action_id,action_revision)
);
REVOKE ALL ON dispatch.return_planning_assignment FROM PUBLIC,"${runtimeRole}";


CREATE OR REPLACE FUNCTION dispatch.station_handback_read(
    p_actor uuid,p_session uuid,p_auth bigint,p_environment text,p_site uuid,p_mode text,p_input jsonb
) RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE
    selected_action uuid;
    action_revision bigint;
    shipment uuid;
    expected jsonb;
    parcel uuid;
    stamp timestamptz;
    proof jsonb;
    planning boolean := p_mode IS NOT DISTINCT FROM 'T14_PLAN';
    duty_end timestamptz;
    grants_end timestamptz;
BEGIN
    IF NOT planning AND p_mode IS DISTINCT FROM 'T14_CURRENT' THEN
        RETURN dispatch.handback_before_current_return(
            p_actor,p_session,p_auth,p_environment,p_site,p_mode,p_input);
    END IF;
    IF current_setting('transaction_isolation')<>'read committed'
       OR p_environment IS DISTINCT FROM 'TEST' OR p_site IS NULL
       OR jsonb_typeof(p_input) IS DISTINCT FROM 'object'
       OR jsonb_typeof(p_input->'expected') IS DISTINCT FROM 'array'
       OR jsonb_array_length(p_input->'expected')=0
    THEN RAISE EXCEPTION 'RETURN_SELECTION_REQUIRED' USING ERRCODE='42501'; END IF;
    selected_action:=(p_input->>'actionId')::uuid;
    action_revision:=(p_input->>'revision')::bigint;
    shipment:=(p_input->>'shipmentId')::uuid;
    expected:=p_input->'expected';
    IF p_input IS DISTINCT FROM jsonb_build_object('actionId',selected_action,'revision',action_revision,
            'shipmentId',shipment,'expected',expected)
    THEN RAISE EXCEPTION 'RETURN_SELECTION_REQUIRED' USING ERRCODE='42501'; END IF;
    IF planning THEN
        IF action_revision IS DISTINCT FROM 2
           OR identity.station_operations_session_bound(p_actor,p_session,p_auth,p_environment) IS NOT TRUE
        THEN RAISE EXCEPTION 'RETURN_PLANNER_REQUIRED' USING ERRCODE='42501'; END IF;

        SELECT d.valid_until INTO duty_end FROM dispatch.return_planning_assignment d
         WHERE d.actor_id=p_actor AND d.station_id=p_site AND d.action_id=selected_action
           AND d.action_revision=2 AND d.revoked_at IS NULL AND d.valid_from<=clock_timestamp()
           AND d.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid FOR SHARE;
        IF NOT FOUND OR duty_end<=clock_timestamp() THEN
            RAISE EXCEPTION 'RETURN_PLANNER_REQUIRED' USING ERRCODE='42501';
        END IF;
        -- Exact preflight permissions. This does not grant inventory, manifest or trip access.
        SELECT min(g.effective_to) INTO grants_end FROM (
            SELECT a.effective_to FROM dispatch.operational_site_assignment a
             WHERE a.site_id=p_site AND a.account_id=p_actor AND a.state='ACTIVE'
               AND a.permission IN ('SITE_READ','TRANSFER_READ','TRANSFER_PREPARE')
               AND a.effective_from<=clock_timestamp() AND isfinite(a.effective_to)
               AND a.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
             ORDER BY a.permission FOR SHARE
        ) g HAVING count(*)=3;
        IF NOT FOUND OR grants_end<=clock_timestamp() OR duty_end<=clock_timestamp()
           OR identity.station_operations_session_bound(p_actor,p_session,p_auth,p_environment) IS NOT TRUE
        THEN RAISE EXCEPTION 'RETURN_PLANNER_REQUIRED' USING ERRCODE='42501'; END IF;
        IF orders.require_current_return_routing(p_actor,selected_action,action_revision,shipment,expected) IS NOT TRUE
        THEN RAISE EXCEPTION 'RETURN_ROUTING_REQUIRED' USING ERRCODE='42501'; END IF;
    ELSE
        IF identity.require_current_return_decider(p_actor,p_session,p_auth,p_environment,
                selected_action,action_revision) IS NOT TRUE
        THEN RAISE EXCEPTION 'RETURN_AUTHORITY_REQUIRED' USING ERRCODE='42501'; END IF;
        IF orders.require_current_return_action(p_actor,selected_action,action_revision,shipment,expected) IS NOT TRUE
        THEN RAISE EXCEPTION 'RETURN_ACTION_REQUIRED' USING ERRCODE='42501'; END IF;
    END IF;

    -- Orders holds restriction and terminal locks. Take assignment and custody
    -- locks in PostgreSQL UUID order, then take a fresh snapshot for the proof.
    PERFORM pg_advisory_xact_lock_shared(730021,1);
    FOR parcel IN SELECT (item->>'parcelId')::uuid FROM jsonb_array_elements(expected) item ORDER BY 1
    LOOP
        PERFORM pg_advisory_xact_lock(hashtextextended('dispatch.delivery_assignment_revision/v1:'||parcel::text,0));
        PERFORM 1 FROM dispatch.pilot_custody c WHERE c.parcel_id=parcel AND c.shipment_id=shipment FOR UPDATE;
        IF NOT FOUND THEN RAISE EXCEPTION 'RETURN_CUSTODY_REQUIRED' USING ERRCODE='42501'; END IF;
    END LOOP;

    stamp:=clock_timestamp();
    SELECT jsonb_agg(jsonb_build_object(
        'shipmentId',r.shipment_id,'parcelId',i.parcel_id,'designationId',r.request_id,
        'designationVersion',c.request_revision,'receiptId',r.id,'stationId',r.site_id,
        'stationVersion',r.site_version,'movementId',r.movement_id,'custodyVersion',i.current_version,
        'confirmedAt',r.confirmed_at) ORDER BY i.parcel_id) INTO proof
    FROM jsonb_array_elements(expected) e
    JOIN dispatch.station_handback_item i ON i.parcel_id=(e->>'parcelId')::uuid
        AND i.request_id=(e->>'designationId')::uuid
    JOIN dispatch.station_handback_receipt r ON r.id=i.receipt_id AND r.shipment_id=shipment
        AND r.site_id=p_site AND r.confirmed_at<=stamp
        AND (NOT planning OR r.id=(e->>'receiptId')::uuid)
    JOIN dispatch.handback_courier_confirmation c ON c.id=r.confirmation_id
        AND c.environment='TEST' AND c.request_revision=(e->>'designationVersion')::bigint
        AND c.confirmed_at<=r.confirmed_at
    JOIN dispatch.carrier_site s ON s.id=r.site_id AND s.type='STATION'
    JOIN dispatch.carrier_site_version v ON v.site_id=s.id AND v.version=r.site_version
        AND v.state='ACTIVE' AND v.environment='TEST' AND v.effective_from<=stamp
        AND (v.effective_to IS NULL OR v.effective_to>stamp)
        AND v.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x
                        WHERE x.site_id=s.id AND x.effective_from<=stamp)
    JOIN dispatch.custody_movement m ON m.id=r.movement_id AND m.movement_kind='STATION_HANDBACK'
        AND m.driver_id=r.courier_id AND m.environment='TEST' AND m.occurred_at=r.confirmed_at
    JOIN dispatch.custody_movement_item b ON b.movement_id=m.id AND b.parcel_id=i.parcel_id
        AND b.shipment_id=shipment AND b.previous_version=i.previous_version AND b.current_version=i.current_version
    JOIN dispatch.pilot_custody h ON h.parcel_id=i.parcel_id AND h.shipment_id=shipment
        AND h.current_holder_kind='SITE' AND h.current_site_code=s.code AND h.current_courier_id IS NULL
        AND h.current_movement_id=r.movement_id AND h.custody_version=i.current_version
    WHERE pg_current_xact_id()::xid NOT IN (r.xmin,i.xmin,c.xmin,m.xmin,b.xmin,h.xmin);
    IF jsonb_array_length(proof) IS DISTINCT FROM jsonb_array_length(expected)
    THEN RAISE EXCEPTION 'RETURN_PROOF_REQUIRED' USING ERRCODE='42501'; END IF;
    IF planning THEN
        IF duty_end<=clock_timestamp() OR grants_end<=clock_timestamp()
           OR identity.station_operations_session_bound(p_actor,p_session,p_auth,p_environment) IS NOT TRUE
        THEN RAISE EXCEPTION 'RETURN_PLANNER_REQUIRED' USING ERRCODE='42501'; END IF;
        -- No receipt details leave the physical owner for a planning check.
        RETURN 'true'::jsonb;
    END IF;
    IF identity.require_current_return_decider(p_actor,p_session,p_auth,p_environment,
            selected_action,action_revision) IS NOT TRUE
    THEN RAISE EXCEPTION 'RETURN_PROOF_REQUIRED' USING ERRCODE='42501'; END IF;
    RETURN proof;
END $$;
RESET ROLE;
