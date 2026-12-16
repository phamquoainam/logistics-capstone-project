-- L011 LOCAL/TEST. Assemble after private-storage and station-scope.
-- COMMAND is private recovery for the issuing clerk. Only that branch can return
-- the original command selection and scan digests. The queue has no label or key.
CREATE FUNCTION dispatch.pickup_receiving_read(
    p_actor uuid,p_session uuid,p_auth bigint,p_environment text,p_site uuid,p_mode text,p_input jsonb
) RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE
    admission jsonb;
    output jsonb;
    command_row dispatch.station_command_receipt;
    locator uuid;
    page_size integer;
    zero_id constant uuid:='00000000-0000-0000-0000-000000000000';
BEGIN
    admission:=dispatch.pickup_receiving_admit(p_actor,p_session,p_auth,p_environment,p_site,
                                              p_mode='COMMAND');
    IF jsonb_typeof(p_input) IS DISTINCT FROM 'object'
    THEN RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514'; END IF;
    BEGIN
        CASE p_mode
            WHEN 'COMMAND' THEN
                locator:=(p_input->>'key')::uuid;
                IF locator IS NULL OR locator=zero_id OR p_input<>jsonb_build_object('key',locator)
                THEN RAISE EXCEPTION 'INVALID_KEY'; END IF;
            WHEN 'DETAIL','RECEIPT' THEN
                locator:=(p_input->>'proofId')::uuid;
                IF locator IS NULL OR locator=zero_id OR p_input<>jsonb_build_object('proofId',locator)
                THEN RAISE EXCEPTION 'INVALID_PROOF'; END IF;
            WHEN 'LIST' THEN
                locator:=(p_input->>'after')::uuid;
                page_size:=(p_input->>'limit')::integer;
                IF locator=zero_id OR page_size IS NULL OR page_size NOT BETWEEN 1 AND 50
                  OR p_input<>jsonb_build_object('after',locator,'limit',page_size)
                THEN RAISE EXCEPTION 'INVALID_PAGE'; END IF;
            ELSE RAISE EXCEPTION 'INVALID_MODE';
        END CASE;
    EXCEPTION WHEN invalid_text_representation OR numeric_value_out_of_range OR raise_exception THEN
        RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';
    END;

    IF p_mode='COMMAND' THEN
        -- A key used by another Station operation cannot become a verified miss.
        SELECT * INTO command_row FROM dispatch.station_command_receipt
         WHERE actor_id=p_actor AND site_id=p_site AND operation_key=locator;
        IF NOT FOUND THEN
            output:=jsonb_build_object('state','ABSENT','key',locator);
        ELSIF command_row.environment=p_environment
          AND command_row.operation IN ('PICKUP_RECEIVING_SCAN','PICKUP_RECEIVING_CONFIRM')
          AND command_row.permission='PICKUP_RECEIVING_CONFIRM'
          AND command_row.result->>'operation'=command_row.operation
          AND command_row.result->>'key'=locator::text
          AND command_row.result#>>'{target,actorId}'=p_actor::text
          AND command_row.result#>>'{target,station,id}'=p_site::text
          AND command_row.result#>>'{target,proofId}'=command_row.target_id::text
          AND EXISTS(SELECT FROM dispatch.station_command_audit a
                     WHERE a.id=command_row.audit_id AND a.actor_id=p_actor AND a.site_id=p_site
                       AND a.operation_key=locator AND a.operation=command_row.operation
                       AND a.target_id=command_row.target_id AND a.input_digest=command_row.input_digest)
        THEN output:=command_row.result;
        ELSE RAISE EXCEPTION 'IDEMPOTENCY_CONFLICT' USING ERRCODE='23514'; END IF;
    ELSIF p_mode='RECEIPT' THEN
        SELECT jsonb_build_object('receiptId',r.id,'proofId',r.proof_id,'shipmentId',r.shipment_id,
               'stationVersion',r.site_version,'confirmedAt',r.occurred_at,'parcelCount',count(i.parcel_id))
          INTO output FROM dispatch.pickup_receiving_receipt r
          JOIN dispatch.pickup_receiving_item i ON i.receipt_id=r.id
         WHERE r.proof_id=locator AND r.site_id=p_site AND r.environment=p_environment
         GROUP BY r.id;
    ELSE
        -- The queue is discovery only. The caller must relock every source before mutation.
        -- A proof in the current transaction has not been handed off by the Courier yet.
        WITH available AS (
            SELECT p.action_id AS proof_id,p.attempt_id,p.attempt_version,p.courier_id,p.recorded_at,
                   d.request_id,d.request_revision,d.assignment_id,d.assignment_version,d.station_version,
                   d.shipment_id
            FROM dispatch.pickup_assignment d JOIN dispatch.pickup_attempt p
              ON (p.assignment_id,p.assignment_version)=(d.assignment_id,d.assignment_version)
            JOIN dispatch.carrier_site_version v ON v.site_id=d.station_id AND v.version=d.station_version
              AND v.environment=p_environment
            WHERE d.kind='ASSIGN' AND d.station_id=p_site AND p.kind='COLLECT' AND p.received
              AND p.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
              AND (p_mode='DETAIL' AND p.action_id=locator
                   OR p_mode='LIST' AND (locator IS NULL OR p.action_id>locator))
              AND NOT EXISTS(SELECT FROM dispatch.pickup_receiving_receipt r WHERE r.proof_id=p.action_id)
            ORDER BY p.action_id LIMIT CASE WHEN p_mode='DETAIL' THEN 1 ELSE page_size+1 END
        ), rows AS (
            SELECT a.proof_id, row_number() OVER (ORDER BY a.proof_id) AS pos,
                jsonb_build_object('proofId',a.proof_id,'attemptId',a.attempt_id,
                    'attemptVersion',a.attempt_version,'assignmentId',a.assignment_id,
                    'assignmentVersion',a.assignment_version,'requestId',a.request_id,
                    'requestVersion',a.request_revision,'stationVersion',a.station_version,
                    'shipmentId',a.shipment_id,'courierId',a.courier_id,'recordedAt',a.recorded_at,
                    'expected',count(i.parcel_id),'scanned',count(s.id)) ||
                CASE WHEN p_mode='DETAIL' THEN jsonb_build_object('parcels',
                    jsonb_agg(jsonb_build_object('parcelId',i.parcel_id,'scanId',s.id,'observedAt',s.observed_at)
                              ORDER BY i.parcel_id))
                ELSE '{}'::jsonb END AS item
            FROM available a JOIN dispatch.pickup_attempt_item i ON i.proof_id=a.proof_id
            LEFT JOIN dispatch.pickup_receiving_scan s ON s.proof_id=a.proof_id AND s.parcel_id=i.parcel_id
                AND s.actor_id=p_actor AND s.site_id=p_site AND s.site_version=a.station_version
                AND s.label_sha256=i.label_sha256 AND s.xmin IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
            GROUP BY a.proof_id,a.attempt_id,a.attempt_version,a.assignment_id,a.assignment_version,
                     a.request_id,a.request_revision,a.station_version,a.shipment_id,a.courier_id,a.recorded_at
        )
        SELECT CASE WHEN p_mode='DETAIL' THEN (jsonb_agg(item)->0)
                    ELSE jsonb_build_object('items',coalesce(jsonb_agg(item ORDER BY pos)
                                FILTER(WHERE pos<=page_size),'[]'::jsonb),
                         'nextAfter',CASE WHEN count(*)>page_size THEN (array_agg(proof_id ORDER BY pos))[page_size] END)
               END INTO output FROM rows;
    END IF;
    IF admission IS DISTINCT FROM dispatch.pickup_receiving_admit(
        p_actor,p_session,p_auth,p_environment,p_site,p_mode='COMMAND')
    THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501'; END IF;
    IF output IS NULL THEN RAISE EXCEPTION 'RESOURCE_NOT_FOUND' USING ERRCODE='23514'; END IF;
    RETURN output;
END $$;
REVOKE ALL ON FUNCTION dispatch.pickup_receiving_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    FROM PUBLIC,"${runtimeRole}";
GRANT EXECUTE ON FUNCTION dispatch.pickup_receiving_read(uuid,uuid,bigint,text,uuid,text,jsonb)
    TO "${runtimeRole}";
