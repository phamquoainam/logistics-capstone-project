-- BC-077 isolated TEST only. Do not reapply the earlier V95 storage slice.
DO $owner$
DECLARE writer name;
BEGIN
    SELECT pg_get_userbyid(nspowner) INTO STRICT writer FROM pg_namespace WHERE nspname='dispatch';
    IF current_database() !~ '^argopost_admin_uat_[a-f0-9]{12}$'
       OR NOT EXISTS (SELECT FROM pg_roles WHERE rolname=writer AND NOT rolcanlogin
           AND NOT rolsuper AND NOT rolcreaterole AND NOT rolcreatedb AND NOT rolreplication AND NOT rolbypassrls)
       OR pg_has_role('${runtimeRole}',writer,'MEMBER')
       OR to_regclass('dispatch.station_handback_item') IS NULL
       OR has_table_privilege('${runtimeRole}','dispatch.station_handback_item','SELECT,INSERT,UPDATE,DELETE')
    THEN RAISE EXCEPTION 'HANDBACK_TEST_BASELINE_REQUIRED' USING ERRCODE='42501'; END IF;
    EXECUTE format('SET LOCAL ROLE %I',writer);
END $owner$;

-- Private admission reused for the command and each subsequent recovery.
-- Take the same Identity and Network locks as V90. No inherited role or site.
CREATE FUNCTION dispatch.handback_admit(
    p_actor uuid,p_session uuid,p_auth bigint,p_environment text,p_site uuid,p_courier boolean
) RETURNS jsonb LANGUAGE plpgsql SET search_path=pg_catalog AS $$
DECLARE
    stamp timestamptz;
    station_version bigint;
    required text[];
    grants jsonb;
    bound boolean;
BEGIN
    IF p_actor IS NULL OR p_session IS NULL OR p_auth IS NULL OR p_auth<1
        OR p_environment IS DISTINCT FROM 'TEST' OR p_site IS NULL OR p_courier IS NULL
        OR current_setting('transaction_isolation')<>'read committed'
    THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501'; END IF;
    PERFORM pg_advisory_xact_lock(5279420865908921433);
    IF p_courier THEN
        bound:=identity.linehaul_courier_session_bound(p_actor,p_session,p_auth,p_environment);
        required:=ARRAY['SITE_READ','DELIVERY_HANDBACK_CONFIRM'];
    ELSE
        bound:=identity.station_operations_session_bound(p_actor,p_session,p_auth,p_environment);
        required:=ARRAY['SITE_READ','STATION_HANDBACK_READ','STATION_HANDBACK_CONFIRM'];
    END IF;
    IF bound IS NOT TRUE THEN RAISE EXCEPTION 'SESSION_INVALID' USING ERRCODE='42501'; END IF;
    PERFORM pg_advisory_xact_lock_shared(730021,1);
    stamp:=clock_timestamp();
    SELECT v.version INTO station_version
      FROM dispatch.carrier_site s JOIN dispatch.carrier_site_version v ON v.site_id=s.id
     WHERE s.id=p_site AND s.type='STATION' AND v.environment=p_environment AND v.state='ACTIVE'
       AND 'SITE_READ'=ANY(v.capabilities) AND 'LINEHAUL_RECEIVING'=ANY(v.capabilities)
       AND (v.effective_to IS NULL OR v.effective_to>stamp)
       AND v.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x
                      WHERE x.site_id=p_site AND x.effective_from<=stamp);
    SELECT jsonb_agg(jsonb_build_array(g.permission,g.id,g.version) ORDER BY g.permission) INTO grants
      FROM dispatch.operational_site_assignment g
     WHERE g.account_id=p_actor AND g.site_id=p_site AND g.permission=ANY(required)
       AND g.state='ACTIVE' AND isfinite(g.effective_from) AND isfinite(g.effective_to)
       AND g.effective_from<=stamp AND g.effective_to>stamp;
    IF station_version IS NULL OR jsonb_array_length(grants) IS DISTINCT FROM cardinality(required)
       OR (CASE WHEN p_courier THEN identity.linehaul_courier_session_bound(p_actor,p_session,p_auth,p_environment)
                ELSE identity.station_operations_session_bound(p_actor,p_session,p_auth,p_environment) END) IS NOT TRUE
    THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501'; END IF;
    RETURN jsonb_build_object('stationVersion',station_version,'grants',grants);
END $$;
REVOKE ALL ON FUNCTION dispatch.handback_admit(uuid,uuid,bigint,text,uuid,boolean)
    FROM PUBLIC,"${runtimeRole}";

-- Reconstruct the complete immutable V93 decision. No proof, contact or label data.
-- The attempt carries the effective assignment, the source carries the original movement.
CREATE FUNCTION dispatch.handback_designation(p_request uuid, p_site uuid, p_version bigint, p_courier uuid)
RETURNS jsonb LANGUAGE sql SET search_path=pg_catalog AS $$
    SELECT jsonb_build_object('request',r.id,'requestVersion',r.revision,'stationVersion',r.station_version,
            'shipment',r.shipment_id,'courier',r.courier_id,'confirmed',true,'items',x.items)
    FROM orders.handback_request r
    CROSS JOIN LATERAL (
        SELECT jsonb_agg(jsonb_build_object('parcel',i.parcel_id,'assignment',a.assignment_id,
                   'assignmentVersion',a.assignment_version,'movement',s.movement_id,
                   'custodyVersion',s.custody_version,'attempt',a.id,'attemptVersion',1,
                   'history',s.id,'historyVersion',d.revision) ORDER BY i.parcel_id) AS items,
               count(*) AS total
          FROM orders.handback_request_item i
          JOIN orders.failed_delivery_source s ON (s.id,s.shipment_id,s.parcel_id,s.courier_id)
               =(i.source_id,i.shipment_id,i.parcel_id,i.courier_id)
          JOIN orders.failed_delivery_attempt a ON (a.id,a.source_id,a.shipment_id,a.parcel_id,a.courier_id)
               =(i.attempt_id,s.id,i.shipment_id,i.parcel_id,i.courier_id)
          JOIN orders.failed_delivery_disposition d ON (d.attempt_id,d.source_id,d.request_id,d.attempt_history)
               =(a.id,s.id,r.id,a.history_version)
         WHERE (i.request_id,i.shipment_id,i.courier_id)=(r.id,r.shipment_id,r.courier_id)
           AND d.kind='HANDBACK' AND d.revision=a.history_version+1
           AND s.environment='TEST' AND s.policy_reference='CUR-07' AND s.policy_version='2026-12-15'
           AND i.xmin<>pg_current_xact_id()::xid AND d.xmin<>pg_current_xact_id()::xid
    ) x
    WHERE (r.id,r.revision,r.station_id,r.station_version,r.courier_id)=(p_request,1,p_site,p_version,p_courier)
      AND r.xmin<>pg_current_xact_id()::xid AND r.item_count=x.total AND x.total>0
      AND x.total=(SELECT count(*) FROM orders.handback_request_item item WHERE item.request_id=r.id)
$$;
REVOKE ALL ON FUNCTION dispatch.handback_designation(uuid,uuid,bigint,uuid)
    FROM PUBLIC,"${runtimeRole}";

-- Only the original caller may inspect the receipt. A Courier can also compare the
-- row just inserted in the same transaction. No external publication until commit.

CREATE FUNCTION dispatch.station_handback_read(
    p_actor uuid,p_session uuid,p_auth bigint,p_environment text,p_site uuid,p_mode text,p_input jsonb
) RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE
    admission jsonb;
    original dispatch.station_command_receipt;
    command_name text;
    command_key uuid;
    command jsonb;
    courier boolean;
    evidence_id uuid;
    designated uuid;
    expected jsonb;
BEGIN
    command_name:=CASE p_mode WHEN 'COURIER_RECEIPT' THEN 'HANDBACK_COURIER_CONFIRM'
        WHEN 'SCAN_RECEIPT' THEN 'HANDBACK_SCAN' WHEN 'STATION_RECEIPT' THEN 'HANDBACK_CONFIRM' END;
    courier:=p_mode='COURIER_RECEIPT';
    IF command_name IS NULL THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;
    admission:=dispatch.handback_admit(p_actor,p_session,p_auth,p_environment,p_site,courier);
    IF jsonb_typeof(p_input) IS DISTINCT FROM 'object'
       OR jsonb_typeof(p_input->'command') IS DISTINCT FROM 'object'
       OR jsonb_typeof(p_input->'key') IS DISTINCT FROM 'string'
       OR (p_input - 'command' - 'key')<>'{}'::jsonb
       OR octet_length(p_input::text)>65536
    THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;
    BEGIN
        command_key:=(p_input->>'key')::uuid;
    EXCEPTION WHEN invalid_text_representation THEN
        RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';
    END;
    IF command_key='00000000-0000-0000-0000-000000000000' OR command_key::text<>p_input->>'key'
    THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;
    command:=p_input->'command';
    PERFORM pg_advisory_xact_lock(hashtextextended('dispatch.station_command_receipt/v1:'||
        p_actor::text||':'||p_site::text||':'||command_key::text,0));
    IF courier THEN
        BEGIN
            designated:=(command->>'request')::uuid;
        EXCEPTION WHEN invalid_text_representation THEN
            RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';
        END;
        IF designated IS NULL OR designated::text<>command->>'request'
            OR designated='00000000-0000-0000-0000-000000000000'
        THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;
        PERFORM pg_advisory_xact_lock(hashtextextended('dispatch.handback_request/v1:'||designated::text,0));
        expected:=dispatch.handback_designation(designated,p_site,(admission->>'stationVersion')::bigint,p_actor);
        IF expected IS NULL THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514'; END IF;
        IF expected IS DISTINCT FROM command THEN
            RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514';
        END IF;
        -- Never deduce unused from the absence of an inner join. Inspect the independent
        -- receipt, audit, unique request and actor/site/key under both transaction locks.
        IF NOT EXISTS(SELECT FROM dispatch.station_command_receipt r
                       WHERE (r.actor_id,r.site_id,r.operation_key)=(p_actor,p_site,command_key))
           AND NOT EXISTS(SELECT FROM dispatch.station_command_audit a
                       WHERE (a.actor_id,a.site_id,a.operation_key)=(p_actor,p_site,command_key))
           AND NOT EXISTS(SELECT FROM dispatch.handback_courier_confirmation c
                       WHERE c.request_id=designated OR
                       (c.courier_id,c.site_id,c.operation_key)=(p_actor,p_site,command_key))
        THEN
            IF admission IS DISTINCT FROM dispatch.handback_admit(p_actor,p_session,p_auth,p_environment,p_site,true)
            THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501'; END IF;
            RETURN jsonb_build_object('state','VERIFIED_UNUSED','observedAt',transaction_timestamp());
        END IF;
        IF EXISTS(SELECT FROM dispatch.handback_courier_confirmation c
                   WHERE (c.request_id=designated AND
                           (c.courier_id,c.site_id,c.operation_key)<>(p_actor,p_site,command_key))
                      OR ((c.courier_id,c.site_id,c.operation_key)=(p_actor,p_site,command_key)
                          AND c.request_id<>designated))
           OR EXISTS(SELECT FROM dispatch.station_command_receipt r
                   WHERE (r.actor_id,r.site_id,r.operation_key)=(p_actor,p_site,command_key)
                     AND (r.operation,r.target_id) IS DISTINCT FROM (command_name,designated))
        THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514'; END IF;
    END IF;

    SELECT r.* INTO original FROM dispatch.station_command_receipt r
      JOIN dispatch.station_command_audit a ON a.id=r.audit_id
       AND (a.actor_id,a.site_id,a.operation_key,a.session_id,a.security_version,a.request_id,
            a.operation,a.target_id,a.result_version,a.input_digest,a.occurred_at)
         =(r.actor_id,r.site_id,r.operation_key,r.session_id,r.security_version,r.request_id,
            r.operation,r.target_id,r.result_version,r.input_digest,r.created_at)
     WHERE r.actor_id=p_actor AND r.site_id=p_site AND r.operation_key=command_key
       AND r.operation=command_name AND r.environment=p_environment
       AND r.permission=CASE WHEN courier THEN 'DELIVERY_HANDBACK_CONFIRM' ELSE 'STATION_HANDBACK_CONFIRM' END
       AND (courier OR r.xmin<>pg_current_xact_id()::xid);
    IF NOT FOUND THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514'; END IF;
    IF original.facts->'command' IS DISTINCT FROM command
       OR original.input_digest IS DISTINCT FROM sha256(convert_to(jsonb_build_array(
            'STATION_HANDBACK_1',p_actor,p_site,p_environment,command_name,command)::text,'UTF8'))
    THEN RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514'; END IF;
    IF original.facts->'admission'->'stationVersion' IS DISTINCT FROM admission->'stationVersion'
    THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501'; END IF;

    IF courier THEN
        SELECT c.id INTO evidence_id FROM dispatch.handback_courier_confirmation c
        WHERE c.request_id=designated AND c.site_version=(admission->>'stationVersion')::bigint
          AND c.shipment_id=(expected->>'shipment')::uuid AND c.item_count=jsonb_array_length(expected->'items')
          AND c.request_revision=1 AND c.environment=p_environment
          AND c.confirmed_at=(original.result->>'confirmedAt')::timestamptz
          AND (c.courier_id,c.site_id,c.operation_key,c.request_id,c.confirmed_at)
            =(p_actor,p_site,command_key,original.target_id,original.created_at);
    ELSIF p_mode='SCAN_RECEIPT' THEN
        SELECT s.id INTO evidence_id FROM dispatch.station_handback_scan s
        WHERE (s.clerk_id,s.site_id,s.operation_key,s.request_id,s.scanned_at)
            =(p_actor,p_site,command_key,original.target_id,original.created_at);
    ELSE
        SELECT r.id INTO evidence_id FROM dispatch.station_handback_receipt r
          JOIN dispatch.handback_courier_confirmation c ON c.id=r.confirmation_id
          JOIN dispatch.custody_movement m ON m.id=r.movement_id
         WHERE (r.clerk_id,r.site_id,r.operation_key,r.request_id,r.confirmed_at)
             =(p_actor,p_site,command_key,original.target_id,original.created_at)
           AND m.driver_id=r.courier_id AND m.environment=p_environment
           AND m.movement_kind='STATION_HANDBACK' AND m.occurred_at=r.confirmed_at
           AND c.item_count=(SELECT count(*) FROM dispatch.station_handback_item i WHERE i.receipt_id=r.id)
           AND c.item_count=(SELECT count(*) FROM dispatch.custody_movement_item i WHERE i.movement_id=m.id);
    END IF;
    IF evidence_id IS NULL OR original.result->>'id' IS DISTINCT FROM evidence_id::text
    THEN RAISE EXCEPTION 'HANDBACK_EVIDENCE_REQUIRED' USING ERRCODE='23514'; END IF;
    IF admission IS DISTINCT FROM dispatch.handback_admit(p_actor,p_session,p_auth,p_environment,p_site,courier)
    THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501'; END IF;
    IF courier THEN RETURN jsonb_build_object('state','RECORDED','result',original.result); END IF;
    RETURN original.result;
END $$;
REVOKE ALL ON FUNCTION dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    FROM PUBLIC,"${runtimeRole}";
GRANT EXECUTE ON FUNCTION dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    TO "${runtimeRole}";
RESET ROLE;
