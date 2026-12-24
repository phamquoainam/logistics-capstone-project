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
    RENAME TO handback_before_release_read;
REVOKE ALL ON FUNCTION dispatch.handback_before_release_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    FROM PUBLIC,"${runtimeRole}";

-- BC-077 TEST. Verify V73 history for a V94 successor under the existing command key.
-- No read of another parcel's live holder. No load or Ops identifiers in the response.
CREATE OR REPLACE FUNCTION dispatch.station_handback_read(
    p_actor uuid,p_session uuid,p_auth bigint,p_environment text,p_site uuid,p_mode text,p_input jsonb
) RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE
    proof jsonb;
    checked jsonb;
    request_id_arg uuid;
    parcel uuid;
BEGIN
    IF p_mode IS DISTINCT FROM 'COURIER_RECEIPT' OR NOT (p_input ? 'originalRelease') THEN
        RETURN dispatch.handback_before_release_read(p_actor,p_session,p_auth,p_environment,p_site,p_mode,p_input);
    END IF;
    IF jsonb_typeof(p_input->'originalRelease') IS DISTINCT FROM 'object'
        OR p_input->'stored' IS DISTINCT FROM 'true'::jsonb OR octet_length((p_input->'originalRelease')::text)>4096
    THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;
    checked:=dispatch.handback_before_release_read(p_actor,p_session,p_auth,p_environment,p_site,p_mode,
        p_input-'originalRelease');
    request_id_arg:=(p_input#>>'{command,request}')::uuid;
    proof:=p_input->'originalRelease';
    parcel:=(proof->>'parcel')::uuid;
    IF checked->>'state' IS DISTINCT FROM 'VERIFIED_UNUSED' AND NOT (
        checked->>'state'='RECORDED' AND EXISTS (
            SELECT FROM dispatch.handback_courier_confirmation c WHERE c.request_id=request_id_arg
              AND c.courier_id=p_actor AND c.site_id=p_site AND c.operation_key=(p_input->>'key')::uuid
              AND c.xmin=pg_current_xact_id()::xid))
    THEN RAISE EXCEPTION 'HANDBACK_SOURCE_REQUIRED' USING ERRCODE='23514'; END IF;
    PERFORM dispatch.require_handback_possession(request_id_arg,p_site,p_actor,transaction_timestamp());
    IF NOT EXISTS (
        SELECT FROM orders.handback_request_item q
        JOIN orders.failed_delivery_source f ON f.id=q.source_id AND f.parcel_id=q.parcel_id
        JOIN orders.failed_delivery_attempt second_try ON second_try.id=q.attempt_id
          AND second_try.source_id=f.id AND second_try.attempt_number=2
        JOIN dispatch.delivery_reattempt_link l ON l.assignment_id=second_try.assignment_id
          AND l.assignment_version=second_try.assignment_version AND l.source_id=f.id
          AND l.original_id=f.assignment_id AND l.original_version=f.assignment_version
          AND l.parcel_id=q.parcel_id AND l.shipment_id=q.shipment_id
          AND l.movement_id=f.movement_id AND l.release_operation_id=f.release_operation_id
          AND l.custody_version=f.custody_version
        JOIN dispatch.delivery_assignment successor ON successor.id=l.assignment_id AND successor.version=l.assignment_version
          AND successor.site_id=p_site AND successor.courier_id=p_actor AND successor.environment=p_environment
        JOIN orders.failed_delivery_attempt first_try ON first_try.id=l.attempt_id AND first_try.source_id=f.id
          AND first_try.attempt_number=1 AND first_try.courier_confirmed
          AND first_try.assignment_id=l.original_id AND first_try.assignment_version=l.original_version
        JOIN orders.failed_delivery_disposition d ON d.id=l.decision_id AND d.kind='REATTEMPT_APPROVED'
          AND d.attempt_id=first_try.id AND d.attempt_history=first_try.history_version
          AND d.decided_at<=successor.created_at AND successor.created_at<=second_try.failed_at
        JOIN dispatch.custody_movement m ON m.id=l.movement_id AND m.occurred_at<=first_try.failed_at
          AND m.movement_kind='STATION_DELIVERY_RELEASE' AND m.origin_site_id=p_site AND m.driver_id=p_actor
        JOIN dispatch.delivery_release_confirmation o ON o.id=m.release_ops_confirmation_id AND o.side='OPS'
          AND o.operation_key=l.release_operation_id AND o.actor_id<>p_actor AND o.site_id=p_site
        JOIN dispatch.station_command_receipt r ON r.actor_id=o.actor_id AND r.site_id=p_site
          AND r.operation_key=o.operation_key AND r.operation='RELEASE_OPS_CONFIRM' AND r.environment=p_environment
          AND r.target_id=l.original_id AND r.result_version=l.original_version AND r.created_at=m.occurred_at
          AND r.session_id=o.session_id AND r.security_version=o.security_version
        JOIN dispatch.station_command_audit a ON a.id=r.audit_id
          AND (a.actor_id,a.site_id,a.operation_key,a.session_id,a.security_version,a.request_id,
              a.operation,a.target_id,a.result_version,a.input_digest,a.occurred_at)
            =(r.actor_id,r.site_id,r.operation_key,r.session_id,r.security_version,r.request_id,
              r.operation,r.target_id,r.result_version,r.input_digest,r.created_at)
        JOIN LATERAL (
            SELECT jsonb_agg(jsonb_build_object('binding',jsonb_build_object('parcelId',i.parcel_id,
                'shipmentId',i.shipment_id),'custodyVersion',i.custody_version) ORDER BY i.parcel_id) AS items,
                jsonb_agg(i.parcel_id ORDER BY i.parcel_id) AS parcels, count(*) AS total
              FROM dispatch.delivery_assignment_item i
              JOIN dispatch.custody_movement_item mi ON mi.movement_id=m.id AND mi.parcel_id=i.parcel_id
                AND mi.shipment_id=i.shipment_id AND mi.previous_version=i.custody_version
                AND mi.current_version=i.custody_version+1
             WHERE i.assignment_id=l.original_id AND i.assignment_version=l.original_version
        ) load ON load.total>0
         WHERE q.request_id=request_id_arg AND q.parcel_id=parcel AND q.courier_id=p_actor
           AND load.total=(SELECT count(*) FROM dispatch.delivery_assignment_item i
                WHERE i.assignment_id=l.original_id AND i.assignment_version=l.original_version)
           AND load.total=(SELECT count(*) FROM dispatch.custody_movement_item i WHERE i.movement_id=m.id)
           AND r.result->'receipt'=jsonb_build_object('operationId',l.release_operation_id,
                'assignmentId',l.original_id,'assignmentVersion',l.original_version,'operation','CONFIRM','replayed',false)
           AND r.result#>'{workspace,load}'=jsonb_build_object('reference',jsonb_build_object(
                'assignmentId',l.original_id,'assignmentVersion',l.original_version),
                'siteId',p_site,'courierId',p_actor,'items',load.items)
           AND r.result#>>'{workspace,side}'='OPS' AND r.result#>'{workspace,scans,parcelIds}'=load.parcels
           AND r.result#>'{workspace,courierConfirmed}'='true'::jsonb AND r.result#>'{workspace,opsConfirmed}'='true'::jsonb
           AND (r.result#>>'{workspace,completed,movementId}')::uuid=m.id
           AND (r.result#>>'{workspace,completed,confirmedAt}')::timestamptz=m.occurred_at
           AND proof=jsonb_build_object('parcel',q.parcel_id,'original',l.original_id,'version',l.original_version,
              'releaseKey',l.release_operation_id,'firstAttempt',first_try.id,'approval',d.id,'revision',d.revision,
              'firstReason',first_try.reason,'secondReason',second_try.reason,
              'firstAt',proof->>'firstAt','assignedAt',proof->>'assignedAt','secondAt',proof->>'secondAt')
           AND (proof->>'firstAt')::timestamptz=first_try.failed_at
           AND (proof->>'assignedAt')::timestamptz=successor.created_at
           AND (proof->>'secondAt')::timestamptz=second_try.failed_at
    ) THEN RAISE EXCEPTION 'HANDBACK_ORIGINAL_RELEASE_REQUIRED' USING ERRCODE='23514'; END IF;
    RETURN checked;
END $$;
REVOKE ALL ON FUNCTION dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    FROM PUBLIC,"${runtimeRole}";
GRANT EXECUTE ON FUNCTION dispatch.station_handback_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    TO "${runtimeRole}";
RESET ROLE;
