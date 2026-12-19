-- BC-049. Candidate after V90 and V91. Isolated LOCAL/TEST only.
-- A replacement is an immutable full assignment. The previous receipt remains historical.
ALTER TABLE dispatch.pickup_assignment
    ADD COLUMN previous_assignment_id uuid REFERENCES dispatch.pickup_assignment(entry_id),
    ADD COLUMN reassignment_reason text,
    DROP CONSTRAINT pickup_assignment_request_id_kind_key,
    DROP CONSTRAINT pickup_assignment_check,
    ADD CONSTRAINT pickup_assignment_revision UNIQUE NULLS NOT DISTINCT (request_id, assignment_version),
    ADD CONSTRAINT pickup_one_successor UNIQUE (previous_assignment_id),
    ADD CONSTRAINT pickup_assignment_chain CHECK (
        CASE WHEN kind='BOOK' THEN
            request_revision=1 AND assignment_id IS NULL AND assignment_version IS NULL AND dispatcher_id IS NULL
            AND courier_id IS NULL AND operation_key IS NULL AND fingerprint IS NULL
            AND previous_assignment_id IS NULL AND reassignment_reason IS NULL
        ELSE assignment_id IS NOT NULL AND assignment_id=entry_id
            AND assignment_version IS NOT NULL AND assignment_version BETWEEN 1 AND 9007199254740991
            AND dispatcher_id IS NOT NULL AND courier_id IS NOT NULL
            AND operation_key IS NOT NULL AND operation_key <> '00000000-0000-0000-0000-000000000000'
            AND fingerprint IS NOT NULL AND octet_length(fingerprint)=32
            AND CASE WHEN assignment_version=1 THEN
                previous_assignment_id IS NULL AND reassignment_reason IS NULL
            ELSE dispatcher_id<>courier_id AND previous_assignment_id IS NOT NULL AND previous_assignment_id<>entry_id
                AND reassignment_reason IS NOT NULL AND length(reassignment_reason) BETWEEN 1 AND 250
                AND reassignment_reason=btrim(reassignment_reason)
                AND reassignment_reason !~ '[[:cntrl:]]' AND reassignment_reason ~ '[^[:space:]]'
            END
        END);

-- Keep the V89 append-only, slot, exact load and proof guards. Re-read under the same
-- transaction lock for both directions of a concurrent first scan versus reassignment.
CREATE OR REPLACE FUNCTION dispatch.guard_pickup_write() RETURNS trigger
LANGUAGE plpgsql SECURITY INVOKER SET search_path=pg_catalog AS $$
DECLARE
    req orders.pickup_request_revision;
    slot merchant.pickup_slot_revision;
    selected dispatch.pickup_assignment;
    observed timestamptz;
    target uuid;
BEGIN
    IF TG_OP <> 'INSERT' OR current_setting('transaction_isolation') <> 'read committed' THEN
        RAISE EXCEPTION 'PICKUP_APPEND_ONLY' USING ERRCODE='23514';
    END IF;
    IF TG_TABLE_NAME='pickup_assignment_item' THEN
        IF NOT EXISTS (SELECT FROM dispatch.pickup_assignment
              WHERE entry_id=NEW.entry_id AND xmin=pg_current_xact_id()::xid) THEN
            RAISE EXCEPTION 'PICKUP_ASSIGNMENT_ITEM_CLOSED' USING ERRCODE='23514';
        END IF;
        RETURN NEW;
    ELSIF TG_TABLE_NAME='pickup_attempt_item' THEN
        -- PilotLabelRenderer v1. Only retain the digest and bind it to this exact parcel.
        IF NEW.label_sha256 IS DISTINCT FROM encode(sha256(convert_to(
             'AP-P-' || replace(NEW.parcel_id::text,'-',''),'UTF8')),'hex') THEN
            RAISE EXCEPTION 'PICKUP_LABEL_MISMATCH' USING ERRCODE='23514';
        END IF;
        IF NOT EXISTS (SELECT FROM dispatch.pickup_attempt a WHERE a.action_id=NEW.action_id
            AND a.xmin=pg_current_xact_id()::xid AND
            ((a.kind='SCAN' AND NEW.proof_id IS NULL) OR
             (a.kind='COLLECT' AND NEW.proof_id=a.action_id AND EXISTS (
                SELECT FROM dispatch.pickup_attempt_item i JOIN dispatch.pickup_attempt s ON s.action_id=i.action_id
                WHERE i.action_id=NEW.scan_id AND i.parcel_id=NEW.parcel_id AND i.proof_id IS NULL
                AND i.label_sha256=NEW.label_sha256 AND s.kind='SCAN' AND s.recorded_at<=a.recorded_at
                AND (s.assignment_id,s.assignment_version,s.attempt_id,s.attempt_version)
                    =(a.assignment_id,a.assignment_version,a.attempt_id,a.attempt_version))))) THEN
            RAISE EXCEPTION 'PICKUP_SCAN_BINDING_REQUIRED' USING ERRCODE='23514';
        END IF;
        RETURN NEW;
    ELSIF TG_TABLE_NAME='pickup_assignment' THEN
        target := NEW.request_id;
    ELSE
        SELECT * INTO selected FROM dispatch.pickup_assignment WHERE kind='ASSIGN'
            AND assignment_id=NEW.assignment_id AND assignment_version=NEW.assignment_version;
        target := selected.request_id;
    END IF;
    IF target IS NULL THEN RAISE EXCEPTION 'PICKUP_REQUEST_REQUIRED' USING ERRCODE='23514'; END IF;
    PERFORM pg_advisory_xact_lock(hashtextextended('orders.pickup_request_revision/v1:' || target::text,0));
    SELECT * INTO req FROM orders.pickup_request_revision WHERE request_id=target ORDER BY revision DESC LIMIT 1;
    SELECT * INTO slot FROM merchant.pickup_slot_revision WHERE slot_id=req.slot_id ORDER BY revision DESC LIMIT 1;
    observed := clock_timestamp();
    IF req.request_id IS NULL OR req.operation='CANCEL' OR slot.slot_id IS NULL
        OR slot.revision<>req.slot_version OR observed<req.recorded_at OR observed>=slot.ends_at
        OR (slot.station_id,slot.station_version)<>(req.station_id,req.station_version)
        OR EXISTS (SELECT FROM dispatch.pilot_custody WHERE shipment_id=req.shipment_id) THEN
        RAISE EXCEPTION 'PICKUP_REQUEST_UNAVAILABLE' USING ERRCODE='23514';
    END IF;
    IF TG_TABLE_NAME='pickup_assignment' THEN
        IF NEW.request_revision IS DISTINCT FROM req.revision THEN
            RAISE EXCEPTION 'PICKUP_STALE_REVISION' USING ERRCODE='23514';
        END IF;
        IF NEW.kind='BOOK' THEN
            IF NOT EXISTS (SELECT FROM orders.pickup_request_revision
                WHERE request_id=target AND revision=1 AND xmin=pg_current_xact_id()::xid) THEN
                RAISE EXCEPTION 'ORIGINAL_PICKUP_BOOKING_REQUIRED' USING ERRCODE='23514';
            END IF;
        ELSIF NOT EXISTS (SELECT FROM dispatch.pickup_assignment WHERE request_id=target AND kind='BOOK'
                AND xmin<>pg_current_xact_id()::xid) THEN
            RAISE EXCEPTION 'PICKUP_BASELINE_REQUIRED' USING ERRCODE='23514';
        END IF;
        IF NEW.kind='ASSIGN' AND NEW.assignment_version>1 THEN
            SELECT * INTO selected FROM dispatch.pickup_assignment old_assignment
             WHERE old_assignment.entry_id=NEW.previous_assignment_id AND old_assignment.kind='ASSIGN'
               AND old_assignment.request_id=target AND old_assignment.request_revision=NEW.request_revision
               AND old_assignment.station_id=NEW.station_id AND old_assignment.station_version=NEW.station_version
               AND old_assignment.shipment_id=NEW.shipment_id
               AND old_assignment.assignment_version=NEW.assignment_version-1
               AND old_assignment.courier_id<>NEW.courier_id AND old_assignment.recorded_at<=observed
               AND old_assignment.xmin<>pg_current_xact_id()::xid;
            IF NOT FOUND OR EXISTS (SELECT FROM dispatch.pickup_assignment
                    WHERE previous_assignment_id=NEW.previous_assignment_id)
                OR EXISTS (SELECT FROM dispatch.pickup_attempt WHERE assignment_id=NEW.previous_assignment_id) THEN
                RAISE EXCEPTION 'PICKUP_REASSIGNMENT_UNAVAILABLE' USING ERRCODE='23514';
            END IF;
        END IF;
    ELSE
        IF EXISTS (SELECT FROM dispatch.pickup_assignment WHERE previous_assignment_id=selected.assignment_id) THEN
            RAISE EXCEPTION 'PICKUP_ASSIGNMENT_SUPERSEDED' USING ERRCODE='23514';
        END IF;
        NEW.first_action := NOT EXISTS (SELECT FROM dispatch.pickup_attempt a WHERE a.assignment_id=selected.assignment_id);
        IF selected.request_revision<>req.revision OR observed<slot.starts_at OR observed<selected.recorded_at
            OR EXISTS (SELECT FROM dispatch.pickup_attempt a WHERE a.assignment_id=selected.assignment_id
              AND (a.kind<>'SCAN' OR a.recorded_at>observed OR
                  (a.attempt_id,a.attempt_version) IS DISTINCT FROM (NEW.attempt_id,NEW.attempt_version))) THEN
            RAISE EXCEPTION 'PICKUP_ATTEMPT_UNAVAILABLE' USING ERRCODE='23514';
        END IF;
    END IF;
    NEW.recorded_at := observed;
    RETURN NEW;
END $$;
