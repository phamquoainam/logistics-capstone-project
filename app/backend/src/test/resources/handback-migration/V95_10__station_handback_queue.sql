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
    RENAME TO handback_before_station_queue_read;
REVOKE ALL ON FUNCTION dispatch.handback_before_station_queue_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    FROM PUBLIC,"${runtimeRole}";

-- BC077-STATION-WEB-1. No new Runtime privilege. The existing actor and Station
-- gates precede pagination. Keep the historical receipt path after transfer.
CREATE INDEX handback_pending_station_idx ON dispatch.handback_courier_confirmation
    (site_id,site_version,id);

CREATE FUNCTION dispatch.station_handback_read(
    p_actor uuid,p_session uuid,p_auth bigint,p_environment text,p_site uuid,p_mode text,p_input jsonb
) RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE
    admission jsonb;
    v_site bigint;
    sought uuid;
    cursor_id uuid:='00000000-0000-0000-0000-000000000000';
    page_size integer:=1;
    candidate dispatch.handback_courier_confirmation;
    designation jsonb;
    items jsonb:='[]';
    parcels jsonb;
    summary jsonb;
    last_id uuid;
    next_id uuid;
BEGIN
    IF p_mode IS NULL OR p_mode NOT IN ('STATION_PENDING','STATION_DETAIL') THEN
        RETURN dispatch.handback_before_station_queue_read(
            p_actor,p_session,p_auth,p_environment,p_site,p_mode,p_input);
    END IF;
    admission:=dispatch.handback_admit(p_actor,p_session,p_auth,p_environment,p_site,false);
    v_site:=(admission->>'stationVersion')::bigint;
    IF jsonb_typeof(p_input) IS DISTINCT FROM 'object' OR octet_length(p_input::text)>512
    THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;
    IF p_mode='STATION_DETAIL' THEN
        sought:=(p_input->>'confirmation')::uuid;
        IF sought IS NULL OR sought=cursor_id
            OR p_input IS DISTINCT FROM jsonb_build_object('confirmation',sought)
        THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;
    ELSE
        page_size:=(p_input->>'limit')::integer;
        IF page_size IS NULL OR page_size NOT BETWEEN 1 AND 20
        THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;
        IF p_input ? 'after' THEN
            cursor_id:=(p_input->>'after')::uuid;
            IF cursor_id IS NULL OR cursor_id='00000000-0000-0000-0000-000000000000'
                OR p_input IS DISTINCT FROM jsonb_build_object('limit',page_size,'after',cursor_id,'stationVersion',v_site)
                OR NOT EXISTS (SELECT FROM dispatch.handback_courier_confirmation c
                    WHERE c.id=cursor_id AND c.site_id=p_site AND c.site_version=v_site
                      AND c.environment=p_environment AND c.courier_id<>p_actor
                      AND c.confirmed_at<transaction_timestamp())
            THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;
        ELSIF p_input IS DISTINCT FROM jsonb_build_object('limit',page_size)
        THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;
    END IF;

    FOR candidate IN
        SELECT c.* FROM dispatch.handback_courier_confirmation c
         WHERE c.site_id=p_site AND c.site_version=v_site AND c.environment=p_environment
           AND c.courier_id<>p_actor AND c.id>cursor_id AND (sought IS NULL OR c.id=sought)
           AND NOT EXISTS (SELECT FROM dispatch.station_handback_receipt r WHERE r.confirmation_id=c.id)
         ORDER BY c.id LIMIT page_size+1
    LOOP
        IF candidate.confirmed_at>=transaction_timestamp()
        THEN RAISE EXCEPTION 'HANDBACK_COMMITTED_CONFIRMATION_REQUIRED' USING ERRCODE='23514'; END IF;
        PERFORM pg_advisory_xact_lock(hashtextextended(
            'dispatch.handback_request/v1:'||candidate.request_id::text,0));
        IF EXISTS (SELECT FROM dispatch.station_handback_receipt r WHERE r.confirmation_id=candidate.id)
        THEN RAISE EXCEPTION 'HANDBACK_SCOPE_CHANGED' USING ERRCODE='23514'; END IF;
        PERFORM dispatch.require_handback_possession(candidate.request_id,p_site,candidate.courier_id,transaction_timestamp());
        designation:=dispatch.handback_designation(candidate.request_id,p_site,v_site,candidate.courier_id);
        IF designation IS NULL OR jsonb_array_length(designation->'items') IS DISTINCT FROM candidate.item_count
           OR designation->>'shipment' IS DISTINCT FROM candidate.shipment_id::text
           OR NOT EXISTS (
                SELECT FROM orders.pilot_shipment s
                JOIN pricing.pilot_quote q ON q.id=s.quote_id AND q.owner_type=s.owner_type
                 AND q.consumed_by=s.id AND q.consumed_at IS NOT NULL AND q.cod_selection IS NULL
                WHERE s.id=candidate.shipment_id AND NOT (s.quote_snapshot ? 'codSelection')
                 AND ((s.owner_type='PERSONAL' AND s.owner_id=q.owner_id)
                   OR (s.owner_type='BUSINESS' AND s.organization_id=q.organization_id)))
        THEN RAISE EXCEPTION 'HANDBACK_EVIDENCE_REQUIRED' USING ERRCODE='23514'; END IF;
        IF jsonb_array_length(items)=page_size THEN next_id:=last_id; EXIT; END IF;
        summary:=jsonb_build_object('confirmation',candidate.id,'request',candidate.request_id,
                'requestVersion',candidate.request_revision,'shipment',candidate.shipment_id,
                'confirmedAt',candidate.confirmed_at,'count',candidate.item_count);
        IF sought IS NOT NULL THEN
            SELECT jsonb_agg(jsonb_build_object('parcel',p->>'parcel','scan',s.id,
                        'scannedAt',s.scanned_at) ORDER BY p->>'parcel')
              INTO parcels FROM jsonb_array_elements(designation->'items') p
              LEFT JOIN dispatch.station_handback_scan s
                ON s.confirmation_id=candidate.id AND s.parcel_id=(p->>'parcel')::uuid
               AND s.clerk_id=p_actor AND s.scanned_at<transaction_timestamp();
            IF jsonb_array_length(parcels) IS DISTINCT FROM candidate.item_count
            THEN RAISE EXCEPTION 'HANDBACK_EVIDENCE_REQUIRED' USING ERRCODE='23514'; END IF;
            summary:=summary||jsonb_build_object('parcels',parcels);
        END IF;
        items:=items||jsonb_build_array(summary);
        last_id:=candidate.id;
    END LOOP;

    IF admission IS DISTINCT FROM dispatch.handback_admit(p_actor,p_session,p_auth,p_environment,p_site,false)
    THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501'; END IF;
    IF sought IS NOT NULL AND last_id IS NULL
    THEN RAISE EXCEPTION 'HANDBACK_CONFIRMATION_REQUIRED' USING ERRCODE='23514'; END IF;
    RETURN jsonb_build_object('stationVersion',v_site,'items',items,'next',next_id);
END $$;
REVOKE ALL ON FUNCTION dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    FROM PUBLIC;
GRANT EXECUTE ON FUNCTION dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    TO "${runtimeRole}";
RESET ROLE;
