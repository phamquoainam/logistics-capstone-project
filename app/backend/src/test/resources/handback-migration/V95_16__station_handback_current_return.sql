DO $owner$
DECLARE writer name;
BEGIN
    SELECT pg_get_userbyid(nspowner) INTO STRICT writer FROM pg_namespace WHERE nspname='dispatch';
    IF current_database() !~ '^argopost_admin_uat_[a-f0-9]{12}$'
       OR NOT EXISTS (SELECT FROM pg_roles WHERE rolname=writer AND NOT rolcanlogin
           AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
       OR pg_has_role('${runtimeRole}',writer,'MEMBER')
       OR NOT has_function_privilege(writer,'identity.require_current_return_decider(uuid,uuid,bigint,text,uuid,bigint)','EXECUTE')
       OR NOT has_function_privilege(writer,'orders.require_current_return_action(uuid,uuid,bigint,uuid,jsonb)','EXECUTE')
       OR has_function_privilege('${runtimeRole}','identity.require_current_return_decider(uuid,uuid,bigint,text,uuid,bigint)','EXECUTE')
       OR has_function_privilege('${runtimeRole}','orders.require_current_return_action(uuid,uuid,bigint,uuid,jsonb)','EXECUTE')
       OR NOT has_function_privilege('${runtimeRole}',
          'dispatch.station_handback_command(uuid,uuid,bigint,uuid,text,uuid,uuid,text,jsonb)','EXECUTE')
       OR has_table_privilege('${runtimeRole}','dispatch.handback_courier_confirmation','SELECT,INSERT,UPDATE,DELETE')
    THEN RAISE EXCEPTION 'HANDBACK_TEST_BASELINE_REQUIRED' USING ERRCODE='42501'; END IF;
    EXECUTE format('SET LOCAL ROLE %I',writer);
END $owner$;

ALTER FUNCTION dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    RENAME TO handback_before_current_return;
REVOKE ALL ON FUNCTION dispatch.handback_before_current_return(uuid,uuid,bigint,text,uuid,text,jsonb)
    FROM PUBLIC,"${runtimeRole}";

-- Read only the complete, committed proof. Other modes retain their own admission.
CREATE FUNCTION dispatch.station_handback_read(
    p_actor uuid,p_session uuid,p_auth bigint,p_environment text,p_site uuid,p_mode text,p_input jsonb
) RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE
    action_id uuid;
    action_revision bigint;
    shipment uuid;
    expected jsonb;
    parcel uuid;
    stamp timestamptz;
    proof jsonb;
BEGIN
    IF p_mode IS DISTINCT FROM 'T14_CURRENT' THEN
        RETURN dispatch.handback_before_current_return(
            p_actor,p_session,p_auth,p_environment,p_site,p_mode,p_input);
    END IF;
    IF current_setting('transaction_isolation')<>'read committed'
       OR p_environment IS DISTINCT FROM 'TEST' OR p_site IS NULL
       OR jsonb_typeof(p_input) IS DISTINCT FROM 'object'
       OR jsonb_typeof(p_input->'expected') IS DISTINCT FROM 'array'
       OR jsonb_array_length(p_input->'expected')=0
    THEN RAISE EXCEPTION 'RETURN_SELECTION_REQUIRED' USING ERRCODE='42501'; END IF;
    action_id:=(p_input->>'actionId')::uuid;
    action_revision:=(p_input->>'revision')::bigint;
    shipment:=(p_input->>'shipmentId')::uuid;
    expected:=p_input->'expected';
    IF p_input IS DISTINCT FROM jsonb_build_object('actionId',action_id,'revision',action_revision,
            'shipmentId',shipment,'expected',expected)
       OR identity.require_current_return_decider(p_actor,p_session,p_auth,p_environment,
            action_id,action_revision) IS NOT TRUE
    THEN RAISE EXCEPTION 'RETURN_AUTHORITY_REQUIRED' USING ERRCODE='42501'; END IF;
    IF orders.require_current_return_action(p_actor,action_id,action_revision,shipment,expected) IS NOT TRUE
    THEN RAISE EXCEPTION 'RETURN_ACTION_REQUIRED' USING ERRCODE='42501'; END IF;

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
       OR identity.require_current_return_decider(p_actor,p_session,p_auth,p_environment,
            action_id,action_revision) IS NOT TRUE
    THEN RAISE EXCEPTION 'RETURN_PROOF_REQUIRED' USING ERRCODE='42501'; END IF;
    RETURN proof;
END $$;
REVOKE ALL ON FUNCTION dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    FROM PUBLIC;
GRANT EXECUTE ON FUNCTION dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    TO "${runtimeRole}";
RESET ROLE;
