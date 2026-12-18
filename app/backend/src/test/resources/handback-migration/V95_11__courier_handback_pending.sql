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
    RENAME TO handback_before_courier_pending;
REVOKE ALL ON FUNCTION dispatch.handback_before_courier_pending(uuid,uuid,bigint,text,uuid,text,jsonb)
    FROM PUBLIC,"${runtimeRole}";

-- BC077-COURIER-PENDING-1. One Orders revision in the authenticated Courier's
-- Station. The only new projection is a boolean. Keep receipt keys private.
CREATE FUNCTION dispatch.station_handback_read(
    p_actor uuid,p_session uuid,p_auth bigint,p_environment text,p_site uuid,p_mode text,p_input jsonb
) RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE
    admission jsonb;
    wanted uuid;
    designation jsonb;
    confirmed dispatch.handback_courier_confirmation;
    proof jsonb;
    pending boolean;
BEGIN
    IF p_mode IS DISTINCT FROM 'COURIER_PENDING' THEN
        RETURN dispatch.handback_before_courier_pending(
            p_actor,p_session,p_auth,p_environment,p_site,p_mode,p_input);
    END IF;
    admission:=dispatch.handback_admit(p_actor,p_session,p_auth,p_environment,p_site,true);
    IF jsonb_typeof(p_input) IS DISTINCT FROM 'object' OR octet_length(p_input::text)>256
    THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;
    BEGIN
        wanted:=(p_input->>'request')::uuid;
    EXCEPTION WHEN invalid_text_representation THEN
        RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';
    END;
    IF wanted IS NULL OR wanted='00000000-0000-0000-0000-000000000000'
       OR p_input IS DISTINCT FROM jsonb_build_object('request',wanted,'requestVersion',1)
    THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;

    PERFORM pg_advisory_xact_lock(hashtextextended('dispatch.handback_request/v1:'||wanted::text,0));
    designation:=dispatch.handback_designation(wanted,p_site,(admission->>'stationVersion')::bigint,p_actor);
    IF designation IS NULL THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514'; END IF;
    SELECT * INTO confirmed FROM dispatch.handback_courier_confirmation WHERE request_id=wanted;
    pending:=NOT FOUND;
    IF pending THEN
        IF NOT EXISTS (
            SELECT FROM orders.pilot_shipment s
            JOIN pricing.pilot_quote q ON q.id=s.quote_id AND q.owner_type=s.owner_type
              AND q.consumed_by=s.id AND q.consumed_at IS NOT NULL AND q.cod_selection IS NULL
            WHERE s.id=(designation->>'shipment')::uuid AND NOT (s.quote_snapshot ? 'codSelection')
              AND NOT EXISTS(SELECT FROM finance.cod_obligation o WHERE o.shipment_id=s.id)
              AND ((s.owner_type='PERSONAL' AND s.owner_id=q.owner_id)
                OR (s.owner_type='BUSINESS' AND s.organization_id=q.organization_id AND EXISTS(
                    SELECT FROM orders.organization_booking_receipt b WHERE b.target_id=s.id
                      AND b.quote_id=q.id AND b.organization_id=s.organization_id)))
        ) THEN RAISE EXCEPTION 'HANDBACK_NON_COD_REQUIRED' USING ERRCODE='23514'; END IF;
        PERFORM dispatch.require_handback_possession(wanted,p_site,p_actor,transaction_timestamp());
    ELSE
        IF confirmed.confirmed_at>=transaction_timestamp()
        THEN RAISE EXCEPTION 'HANDBACK_COMMITTED_CONFIRMATION_REQUIRED' USING ERRCODE='23514'; END IF;
        -- Reuse the historical non-COD, audit and receipt checks even after Station receipt.
        proof:=dispatch.handback_before_courier_pending(
            p_actor,p_session,p_auth,p_environment,p_site,'COURIER_RECEIPT',
            jsonb_build_object('key',confirmed.operation_key,'command',designation,'stored',true));
        IF proof->>'state' IS DISTINCT FROM 'RECORDED' OR proof->'verifiedNonCod' IS DISTINCT FROM 'true'::jsonb
           OR proof#>>'{stored,id}' IS DISTINCT FROM confirmed.id::text
        THEN RAISE EXCEPTION 'HANDBACK_EVIDENCE_REQUIRED' USING ERRCODE='23514'; END IF;
    END IF;
    IF admission IS DISTINCT FROM dispatch.handback_admit(p_actor,p_session,p_auth,p_environment,p_site,true)
    THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501'; END IF;
    RETURN to_jsonb(pending);
END $$;
REVOKE ALL ON FUNCTION dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    FROM PUBLIC;
GRANT EXECUTE ON FUNCTION dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    TO "${runtimeRole}";
RESET ROLE;
