-- L011 LOCAL/TEST. Assemble after private-storage and station-scope.
-- COMMAND is private recovery for the issuing clerk. Only that branch can return
-- the original command selection and scan digests. The queue has no label or key.
CREATE FUNCTION dispatch.pickup_receiving_read(
    p_actor uuid,p_session uuid,p_auth bigint,p_environment text,p_site uuid,p_mode text,p_input jsonb
) RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE
    admission jsonb;
    checked_scope jsonb;
    stamp timestamptz;
    output jsonb;
    command_row dispatch.station_command_receipt;
    locator uuid;
    page_size integer;
    zero_id constant uuid:='00000000-0000-0000-0000-000000000000';
BEGIN
    -- CUR05-HANDOVER-READ: the original Courier is not a receiving clerk. Keep
    -- the two audiences disjoint even for an empty page or an invalid cursor.
    IF p_mode IN ('COURIER_PENDING','COURIER_RECEIVED') THEN
        IF p_actor IS NULL OR p_session IS NULL OR p_auth IS NULL OR p_auth<1 OR p_site IS NULL
          OR p_environment IS NULL OR p_environment NOT IN ('LOCAL','TEST')
          OR current_setting('transaction_isolation')<>'read committed'
        THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501'; END IF;
        PERFORM pg_advisory_xact_lock(5279420865908921433);
        PERFORM pg_advisory_xact_lock_shared(730021,1);
        FOR pass IN 1..2 LOOP
            IF identity.linehaul_courier_session_bound(p_actor,p_session,p_auth,p_environment) IS NOT TRUE
            THEN RAISE EXCEPTION 'SESSION_INVALID' USING ERRCODE='42501'; END IF;
            stamp:=clock_timestamp();
            SELECT jsonb_build_array(v.version,jsonb_agg(jsonb_build_array(g.permission,g.id,g.version)
                                                         ORDER BY g.permission))
            INTO checked_scope
            FROM dispatch.carrier_site s JOIN dispatch.carrier_site_version v ON v.site_id=s.id
            JOIN dispatch.operational_site_assignment g ON g.site_id=s.id AND g.account_id=p_actor
            WHERE s.id=p_site AND s.type='STATION' AND v.environment=p_environment AND v.state='ACTIVE'
              AND 'SITE_READ'=ANY(v.capabilities) AND (v.effective_to IS NULL OR v.effective_to>stamp)
              AND v.version=(SELECT max(x.version) FROM dispatch.carrier_site_version x
                             WHERE x.site_id=p_site AND x.effective_from<=stamp)
              AND g.permission IN ('SITE_READ','PICKUP_TASK_READ') AND g.state='ACTIVE'
              AND isfinite(g.effective_from) AND isfinite(g.effective_to)
              AND g.effective_from<=stamp AND g.effective_to>stamp
            GROUP BY v.version HAVING count(*)=2 AND count(DISTINCT g.permission)=2;
            IF checked_scope IS NULL OR (pass=2 AND admission IS DISTINCT FROM checked_scope)
            THEN RAISE EXCEPTION 'AUTHORITY_REQUIRED' USING ERRCODE='42501'; END IF;
            IF pass=2 THEN RETURN output; END IF;
            admission:=checked_scope;
            BEGIN
                locator:=(p_input->>'after')::uuid;
                page_size:=(p_input->>'limit')::integer;
                IF locator=zero_id OR page_size IS NULL OR page_size NOT BETWEEN 1 AND 50
                  OR p_input IS DISTINCT FROM jsonb_build_object('after',locator,'limit',page_size)
                THEN RAISE EXCEPTION 'INVALID_PAGE'; END IF;
            EXCEPTION WHEN invalid_text_representation OR numeric_value_out_of_range OR raise_exception THEN
                RAISE EXCEPTION 'VALIDATION_FAILED' USING ERRCODE='23514';
            END;

            -- One snapshot for the proof, holder and receipt. Select before checking
            -- evidence: a broken set must stop the page, never become an empty list.
            WITH page AS MATERIALIZED (
                SELECT d.assignment_id,d.assignment_version,d.station_id,d.station_version,d.shipment_id,
                       d.request_id,d.request_revision,p.recorded_at,p.action_id,p.attempt_id,p.attempt_version,
                       r.id AS receipt_id,r.occurred_at AS received_at,r.movement_id,
                       r.xmin AS receipt_tx,p.xmin AS proof_tx
                FROM dispatch.pickup_assignment d
                JOIN dispatch.pickup_attempt p ON p.assignment_id=d.assignment_id
                  AND p.assignment_version=d.assignment_version AND p.kind='COLLECT' AND p.received
                LEFT JOIN dispatch.pickup_receiving_receipt r ON r.proof_id=p.action_id
                WHERE d.kind='ASSIGN' AND d.station_id=p_site AND d.courier_id=p_actor AND p.courier_id=p_actor
                  AND (locator IS NULL OR d.assignment_id>locator)
                  AND (r.id IS NULL)=(p_mode='COURIER_PENDING')
                ORDER BY d.assignment_id LIMIT page_size+1
            ), checked AS (
                SELECT a.*,row_number() OVER (ORDER BY a.assignment_id) AS pos,
                       parcels.ids,
                       a.proof_tx IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
                       AND cardinality(parcels.ids)>0 AND parcels.intact
                       AND EXISTS (SELECT FROM dispatch.carrier_site_version v WHERE v.site_id=p_site
                                   AND v.version=a.station_version AND v.environment=p_environment)
                       AND CASE WHEN a.receipt_id IS NULL THEN parcels.in_custody ELSE
                           a.receipt_tx IS DISTINCT FROM pg_current_xact_id_if_assigned()::xid
                           AND a.received_at>=a.recorded_at
                           AND EXISTS (
                               SELECT FROM dispatch.pickup_receiving_receipt r
                               JOIN dispatch.custody_movement m ON m.id=r.movement_id AND m.pickup_receipt_id=r.id
                               JOIN dispatch.carrier_site s ON s.id=r.site_id AND s.code=r.station_code
                               WHERE r.id=a.receipt_id AND r.courier_id=p_actor AND r.environment=p_environment
                                 AND (r.site_id,r.site_version,r.assignment_id,r.assignment_version,r.shipment_id)
                                     =(p_site,a.station_version,a.assignment_id,a.assignment_version,a.shipment_id)
                                 AND (r.attempt_id,r.attempt_version,r.request_id,r.request_revision)
                                     =(a.attempt_id,a.attempt_version,a.request_id,a.request_revision)
                                 AND m.movement_kind='PICKUP_STATION_RECEIVING' AND m.driver_id=p_actor
                                 AND m.environment=p_environment AND m.occurred_at=a.received_at)
                           AND parcels.ids=ARRAY(SELECT i.parcel_id FROM dispatch.pickup_receiving_item i
                               WHERE i.receipt_id=a.receipt_id AND i.movement_id=a.movement_id
                                 AND i.previous_version=1 AND i.current_version=2 ORDER BY i.parcel_id)
                           AND parcels.ids=ARRAY(SELECT m.parcel_id FROM dispatch.custody_movement_item m
                               WHERE m.movement_id=a.movement_id AND m.shipment_id=a.shipment_id
                                 AND m.previous_version=1 AND m.current_version=2 ORDER BY m.parcel_id)
                           AND cardinality(parcels.ids)=(SELECT count(*) FROM dispatch.custody_movement_item m
                                                        WHERE m.movement_id=a.movement_id)
                       END AS verified
                FROM page a
                CROSS JOIN LATERAL (
                    SELECT array_agg(e.parcel_id ORDER BY e.parcel_id) AS ids,
                           bool_and(i.scan_id IS NOT NULL) AS intact,
                           bool_and(c.parcel_id IS NOT NULL AND c.current_holder_kind='COURIER'
                               AND c.current_courier_id IS NOT DISTINCT FROM p_actor AND c.custody_version=1
                               AND c.current_site_code IS NULL AND c.current_movement_id IS NULL) AS in_custody
                    FROM dispatch.pickup_assignment_item e
                    LEFT JOIN dispatch.pickup_attempt_item i ON i.proof_id=a.action_id AND i.parcel_id=e.parcel_id
                    LEFT JOIN dispatch.pilot_custody c ON c.parcel_id=e.parcel_id AND c.shipment_id=a.shipment_id
                      AND c.pickup_proof_id=i.proof_id AND c.pickup_scan_id=i.scan_id
                      AND c.actor_id=p_actor AND c.occurred_at=a.recorded_at
                    WHERE e.entry_id=a.assignment_id
                ) parcels
            )
            SELECT CASE WHEN count(*) FILTER (WHERE verified IS NOT TRUE)=0 THEN jsonb_build_object(
                'items',coalesce(jsonb_agg(jsonb_build_object(
                    'assignmentId',assignment_id,'assignmentVersion',assignment_version,'stationId',station_id,
                    'parcelIds',ids,'collectedAt',recorded_at,'receiptId',receipt_id,'receivedAt',received_at)
                    ORDER BY pos) FILTER (WHERE pos<=page_size),'[]'::jsonb),
                'nextAfter',CASE WHEN count(*)>page_size THEN (array_agg(assignment_id ORDER BY pos))[page_size] END)
                END INTO output FROM checked;
            IF output IS NULL THEN RAISE EXCEPTION 'PICKUP_EVIDENCE_UNAVAILABLE' USING ERRCODE='23514'; END IF;
        END LOOP;
    END IF;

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
