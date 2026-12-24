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

-- Original clerk recovery only. V95.6 verifies the actor, original command,
-- shipment, scan set and movement first. Never require current possession here.
CREATE OR REPLACE FUNCTION dispatch.station_handback_read(
    p_actor uuid,p_session uuid,p_auth bigint,p_environment text,p_site uuid,p_mode text,p_input jsonb
) RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE checked jsonb;
BEGIN
    IF p_mode IS DISTINCT FROM 'STATION_RECEIPT' OR NOT (p_input ? 'stored') THEN
        RETURN dispatch.handback_before_station_history_read(
            p_actor,p_session,p_auth,p_environment,p_site,p_mode,p_input);
    END IF;
    IF jsonb_typeof(p_input) IS DISTINCT FROM 'object' OR p_input->'stored' IS DISTINCT FROM 'true'::jsonb
    THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;
    checked:=dispatch.handback_before_station_history_read(
        p_actor,p_session,p_auth,p_environment,p_site,p_mode,p_input-'stored');
    IF checked->>'state'='VERIFIED_UNUSED' THEN RETURN checked; END IF;
    IF checked->>'state' IS DISTINCT FROM 'RECORDED'
    THEN RAISE EXCEPTION 'HANDBACK_EVIDENCE_REQUIRED' USING ERRCODE='23514'; END IF;
    -- The write path needs its own provisional result for the deferred integrity
    -- check. Historical lookup must not issue an Orders proof for that result.
    -- V95.6 binds confirmedAt to the server transaction timestamp. This also
    -- excludes a provisional row inserted under a savepoint with a distinct xmin.
    IF (checked#>>'{result,confirmedAt}')::timestamptz IS NULL
       OR (checked#>>'{result,confirmedAt}')::timestamptz >= transaction_timestamp()
    THEN RAISE EXCEPTION 'HANDBACK_COMMITTED_RECEIPT_REQUIRED' USING ERRCODE='23514'; END IF;
    IF NOT EXISTS (
        SELECT FROM orders.pilot_shipment s
        JOIN pricing.pilot_quote q ON q.id=s.quote_id AND q.owner_type=s.owner_type
          AND q.consumed_by=s.id AND q.consumed_at IS NOT NULL AND q.cod_selection IS NULL
        WHERE s.id=(p_input#>>'{command,shipment}')::uuid AND NOT (s.quote_snapshot ? 'codSelection')
          AND NOT EXISTS(SELECT FROM finance.cod_obligation o WHERE o.shipment_id=s.id)
          AND ((s.owner_type='PERSONAL' AND s.owner_id=q.owner_id)
            OR (s.owner_type='BUSINESS' AND s.organization_id=q.organization_id AND EXISTS(
                SELECT FROM orders.organization_booking_receipt b WHERE b.target_id=s.id
                  AND b.quote_id=q.id AND b.organization_id=s.organization_id)))
    ) THEN RAISE EXCEPTION 'HANDBACK_NON_COD_REQUIRED' USING ERRCODE='23514'; END IF;
    RETURN checked;
END $$;
RESET ROLE;
