DO $owner$
DECLARE writer name;
BEGIN
    SELECT pg_get_userbyid(nspowner) INTO STRICT writer FROM pg_namespace WHERE nspname='dispatch';
    IF current_database() !~ '^argopost_admin_uat_[a-f0-9]{12}$'
       OR NOT EXISTS (SELECT FROM pg_roles WHERE rolname=writer AND NOT rolcanlogin
           AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
       OR pg_has_role('${runtimeRole}',writer,'MEMBER')
       OR NOT has_function_privilege('${runtimeRole}',
          'dispatch.station_handback_command(uuid,uuid,bigint,uuid,text,uuid,uuid,text,jsonb)','EXECUTE')
       OR has_table_privilege('${runtimeRole}','dispatch.handback_courier_confirmation','SELECT,INSERT,UPDATE,DELETE')
    THEN RAISE EXCEPTION 'HANDBACK_TEST_BASELINE_REQUIRED' USING ERRCODE='42501'; END IF;
    EXECUTE format('SET LOCAL ROLE %I',writer);
END $owner$;

ALTER FUNCTION dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    RENAME TO handback_before_station_locator;
REVOKE ALL ON FUNCTION dispatch.handback_before_station_locator(uuid,uuid,bigint,text,uuid,text,jsonb)
    FROM PUBLIC,"${runtimeRole}";

-- Resolve only the missing internal revision for a recorded command of this clerk.
-- Use the historical verifier for exact scans, command, audit, movement and non-COD.
CREATE FUNCTION dispatch.station_handback_read(
    p_actor uuid,p_session uuid,p_auth bigint,p_environment text,p_site uuid,p_mode text,p_input jsonb
) RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE
    admission jsonb;
    operation_id uuid;
    confirmation dispatch.handback_courier_confirmation;
    command jsonb;
    checked jsonb;
BEGIN
    IF p_mode IS DISTINCT FROM 'STATION_LOCATOR' THEN
        RETURN dispatch.handback_before_station_locator(
            p_actor,p_session,p_auth,p_environment,p_site,p_mode,p_input);
    END IF;
    admission:=dispatch.handback_admit(p_actor,p_session,p_auth,p_environment,p_site,false);
    IF jsonb_typeof(p_input) IS DISTINCT FROM 'object' OR octet_length(p_input::text)>65536
       OR jsonb_typeof(p_input->'scanIds') IS DISTINCT FROM 'array'
    THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;
    BEGIN
        operation_id:=(p_input->>'key')::uuid;
    EXCEPTION WHEN invalid_text_representation THEN
        RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';
    END;
    IF operation_id IS NULL OR operation_id='00000000-0000-0000-0000-000000000000'
    THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;
    PERFORM pg_advisory_xact_lock(hashtextextended('dispatch.station_command_receipt/v1:'||
        p_actor::text||':'||p_site::text||':'||operation_id::text,0));
    SELECT c.* INTO confirmation FROM dispatch.station_handback_receipt r
      JOIN dispatch.handback_courier_confirmation c ON c.id=r.confirmation_id
     WHERE r.clerk_id=p_actor AND r.site_id=p_site AND r.operation_key=operation_id
       AND r.site_version=(admission->>'stationVersion')::bigint AND c.environment=p_environment
       AND r.confirmed_at<transaction_timestamp();
    IF NOT FOUND OR p_input IS DISTINCT FROM jsonb_build_object(
        'key',operation_id,'stationVersion',confirmation.site_version,'confirmation',confirmation.id,
        'shipment',confirmation.shipment_id,'scanIds',p_input->'scanIds','confirmed',true)
    THEN RAISE EXCEPTION 'HANDBACK_EVIDENCE_REQUIRED' USING ERRCODE='23514'; END IF;
    command:=(p_input-'key')||jsonb_build_object(
        'request',confirmation.request_id,'requestVersion',confirmation.request_revision);
    checked:=dispatch.handback_before_station_locator(p_actor,p_session,p_auth,p_environment,p_site,
        'STATION_RECEIPT',jsonb_build_object('key',operation_id,'command',command,'stored',true));
    IF checked->>'state' IS DISTINCT FROM 'RECORDED'
       OR admission IS DISTINCT FROM dispatch.handback_admit(p_actor,p_session,p_auth,p_environment,p_site,false)
    THEN RAISE EXCEPTION 'HANDBACK_EVIDENCE_REQUIRED' USING ERRCODE='23514'; END IF;
    RETURN jsonb_build_object('stationVersion',confirmation.site_version,
        'request',confirmation.request_id,'requestVersion',confirmation.request_revision);
END $$;
REVOKE ALL ON FUNCTION dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    FROM PUBLIC;
GRANT EXECUTE ON FUNCTION dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    TO "${runtimeRole}";
RESET ROLE;
